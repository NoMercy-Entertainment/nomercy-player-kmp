// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ass

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tv.nomercy.libass.AssRenderer
import tv.nomercy.libass.AssRenderers
import tv.nomercy.libass.AssetKind
import tv.nomercy.libass.Failure
import tv.nomercy.libass.FontSources
import tv.nomercy.libass.LibassEngine
import tv.nomercy.libass.LibassEngineOptions
import tv.nomercy.libass.RendererError
import tv.nomercy.libass.TrackInput
import tv.nomercy.libass.TrackSource
import tv.nomercy.libass.fonts.TwoTierFontCache
import tv.nomercy.player.core.errors.Severity
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.plugin.Plugin
import tv.nomercy.player.core.plugin.PluginManifest
import tv.nomercy.player.core.ports.FetchResponse
import tv.nomercy.player.core.ports.PlatformContext
import tv.nomercy.player.core.ports.SubtitleTrack
import tv.nomercy.player.core.ports.UrlCategory
import tv.nomercy.player.video.item.VideoPlaylistItem

/** The UI uses the same native renderer for its existing frame clock. */
public class AssSubtitlesPlugin internal constructor(
	private val renderer: AssRenderer,
	cache: TwoTierFontCache? = null,
	options: LibassEngineOptions = LibassEngineOptions(),
) : Plugin<SubtitleOptions>() {
	public companion object {
		/** Loads the engine, so call it off the main thread. Null without libass: see [whyUnavailable]. */
		public fun create(
			context: PlatformContext,
			cache: TwoTierFontCache? = null,
			options: LibassEngineOptions = LibassEngineOptions(),
		): AssSubtitlesPlugin? =
			AssRenderers.create(context.forEngine())?.let { renderer -> AssSubtitlesPlugin(renderer, cache, options) }

		public fun whyUnavailable(): String? = AssRenderers.whyUnavailable()
	}

	override val manifest: PluginManifest =
		object : PluginManifest {
			override val id: String = "ass-subtitles"
			override val version: String = "0.19.0"
		}

	override val options: SubtitleOptions = SubtitleOptions()

	/** Called on the subtitle worker after a track or font change, including while paused. */
	@kotlin.concurrent.Volatile
	public var onFrameInvalidated: (() -> Unit)? = null

	internal var dispatcher: CoroutineDispatcher = Dispatchers.Default.limitedParallelism(1)
	internal var deviceBudgetBytes: Long = deviceWholeFileBudgetBytes()
	private val worker by lazy { CoroutineScope(SupervisorJob() + dispatcher) }
	private var loading: Job? = null
	internal val changes: TrackChanges = TrackChanges()

	@kotlin.concurrent.Volatile
	private var disposed = false
	private var unsubscribe: (() -> Unit)? = null

	@kotlin.concurrent.Volatile
	private var fontRequests = FontRequests()

	private val engine =
		LibassEngine(renderer, cache, options) { url, kind ->
			val fonts = checkNotNull(currentCoroutineContext()[TrackFonts])
			if (kind == AssetKind.Subtitle) {
				whole.read(url) { options -> fetch(url, options) }.also { fonts.script(it) }
			} else {
				val address = resolveUrl(fonts.request(url), UrlCategory.FONT)
				fonts.receive(url, fontBytes(url) { fonts.inTurn { fetch(address.href) } })
			}
		}

	private val whole =
		WholeFileFallback(
			limit = { (resolvedOptions ?: this.options).wholeFileLimitBytes },
			budget = { deviceBudgetBytes },
			tooLarge = { url, bytes, limit, cause ->
				report(
					"video:subtitles/too-large",
					"The subtitle is too large for this device.",
					Severity.WARNING,
					cause,
					buildMap {
						put("url", url.substringBefore('?'))
						bytes?.let { put("sizeBytes", it) }
						limit?.let { put("limitBytes", it) }
					},
				)
			},
		) { url, fallback, cause ->
			report(
				"video:subtitles/windows-failed",
				"The subtitle could not be read in parts.",
				Severity.WARNING,
				cause,
				mapOf("url" to url, "fallback" to fallback),
			)
		}

	private val reading =
		TrackReading(
			engine,
			changes,
			whole,
			object : ReadingPorts {
				override val scope: CoroutineScope get() = worker

				override suspend fun fetch(url: String): FetchResponse = this@AssSubtitlesPlugin.fetch(url)

				override suspend fun loadTrack(
					selection: Selection,
					source: TrackSource,
				): Boolean {
					val fonts = TrackFonts(fontRequests, selection.fonts)
					val loaded = withContext(fonts) { engine.loadTrack(TrackInput(selection.url, source, fonts.sources)) }
					if (!selected(selection)) return true
					if (loaded.events == 0 && fonts.hasDialogue) return false
					val details = fonts.shortfall(engine.loadedFonts)
					val failure = Failure.FONT_MISSING
					if (details.isNotEmpty()) report(failure.code, failure.suggestion, context = details)
					return true
				}

				override fun selected(selection: Selection): Boolean = current == selection && !disposed

				override fun shown() {
					onFrameInvalidated?.invoke()
				}

				override fun reload(selection: Selection) {
					loading = worker.launch { install(selection) }
				}

				override fun drop(failure: Failure?) {
					current = null
					if (failure != null) report(failure.code, failure.suggestion, Severity.WARNING)
				}
			},
		)

	@kotlin.concurrent.Volatile
	private var current: Selection? = null

	@kotlin.concurrent.Volatile
	private var exhausted: String? = null
	private var available = emptyList<SubtitleTrack>()
	public val loadedFonts: List<String> get() = engine.loadedFonts

	public fun subtitle(): String? = current?.url

	public fun renderer(): AssRenderer = renderer

	public fun fonts(): List<String> = loadedFonts

	override fun use() {
		fontRequests = FontRequests(resolvedOptions ?: options)
		unsubscribe =
			engine.on { error ->
				val cause = error.cause
				if (!whole.hasTold(cause)) {
					val failure = error.failure
					val context = if (cause is FontReadFailure) mapOf("fileName" to cause.fileName) else emptyMap()
					report(failure.code, failure.suggestion, failure.playerSeverity(), error, context)
				}
			}
		// A list update only changes how the next selection index resolves.
		// Core sends the active selection after adopting each item's files.
		on(CoreEvents.Subtitles) { payload ->
			available = payload.tracks.filterIsInstance<SubtitleTrack>()
		}
		on(CoreEvents.Subtitle) { payload ->
			select(payload.track?.let { available.getOrNull(it.toInt()) ?: selectedSubtitle() })
		}
		on(CoreEvents.Time) { payload -> reading.moved(payload.time, seek = false) }
		on(CoreEvents.Seek) { payload -> reading.moved(payload.time, seek = true) }
		on(CoreEvents.Item) {
			fontRequests = FontRequests(resolvedOptions ?: options)
			reading.newItem()
		}
		selectedSubtitle()?.let(::select)
	}

	private fun select(track: SubtitleTrack?) {
		if (disposed) return
		val url = track?.url?.takeIf { isStyledSubtitle(track.format, it) }
		if (url != null && url == exhausted) return
		exhausted = null
		val selection = url?.let { Selection(it, itemFonts(), track.windows) }
		if (current == selection) return
		current = selection
		loading?.cancel()
		reading.close()
		loading =
			worker.launch {
				if (selection == null) clearRenderer() else install(selection)
			}
	}

	private fun itemFonts(): FontSources {
		val entry = item() as? VideoPlaylistItem
		return FontSources(entry?.fontManifestUrl, entry?.fontUrls.orEmpty())
	}

	private fun listedWindows(url: String): String? {
		val listed = available + (item() as? VideoPlaylistItem)?.subtitles.orEmpty()
		return listed.firstOrNull { it.url == url }?.windows
	}

	public suspend fun subtitle(url: String?) {
		if (url == null) clear() else load(url, null)
	}

	private suspend fun clearRenderer(): Unit =
		changes.during {
			engine.clearTrack()
			onFrameInvalidated?.invoke()
		}

	public suspend fun clear() {
		exhausted = null
		current = null
		loading?.cancel()
		reading.close()
		withContext(dispatcher) { clearRenderer() }
	}

	public suspend fun load(
		subtitleUrl: String,
		fontManifestUrl: String?,
	): Boolean {
		if (disposed || subtitleUrl == exhausted) return false
		exhausted = null
		val selection = Selection(subtitleUrl, FontSources(fontManifestUrl), listedWindows(subtitleUrl))
		current = selection
		loading?.cancel()
		reading.close()
		return withContext(dispatcher) { install(selection) }
	}

	private suspend fun install(selection: Selection): Boolean {
		if (current != selection || disposed) return false
		return changes.during {
			try {
				read(selection)
			} finally {
				val replaced = current?.let { it.url != selection.url } ?: false
				if (!disposed && !replaced) onFrameInvalidated?.invoke()
			}
		}
	}

	private suspend fun read(selection: Selection): Boolean =
		try {
			reading.load(selection)
		} catch (error: RendererError) {
			if (current == selection) giveUp(selection, error.failure)
			false
		} catch (
			@Suppress("TooGenericExceptionCaught") error: Error,
		) {
			// Already told as too large. Apple's engine passes an Error through, so the track is dropped here.
			if (!whole.hasTold(error)) throw error
			if (current == selection) giveUp(selection, Failure.ENGINE_OUT_OF_MEMORY)
			false
		}

	private fun giveUp(
		selection: Selection,
		failure: Failure,
	) {
		if (failure == Failure.TRACK_SUPERSEDED) return
		if (failure == Failure.ENGINE_OUT_OF_MEMORY) exhausted = selection.url
		current = null
	}

	public suspend fun addFontLate(
		fileName: String,
		data: ByteArray,
	) {
		withContext(dispatcher) {
			changes.during {
				engine.addFontLate(fileName, data)
				onFrameInvalidated?.invoke()
			}
		}
	}

	override fun dispose() {
		if (disposed) return
		disposed = true
		onFrameInvalidated = null
		current = null
		loading?.cancel()
		reading.close()
		worker.launch {
			unsubscribe?.invoke()
			try {
				engine.close()
			} finally {
				worker.cancel()
			}
		}
	}
}

/** 10 MiB, the web plugin's default. */
private const val DEFAULT_WHOLE_FILE_LIMIT_BYTES = 10_485_760L

private fun Failure.playerSeverity(): Severity =
	if (this == Failure.TRACK_INVALID) Severity.WARNING else Severity.fromToken(severity)

private class FontReadFailure(
	url: String,
	cause: Throwable? = null,
) : Exception(cause) {
	val fileName = url.substringBefore('?').substringBefore('#').substringAfterLast('/')
}

/** The engine requests both the manifest and individual faces as font assets. */
private suspend fun fontBytes(
	url: String,
	fetch: suspend () -> FetchResponse,
): ByteArray {
	val response =
		runCatching { fetch().requireOk() }.getOrElse { cause ->
			if (cause !is Exception || cause is CancellationException) throw cause
			throw FontReadFailure(url, cause)
		}
	return response.fontData(url)
}

private fun FetchResponse.fontData(url: String): ByteArray {
	val data = bytes
	if (data != null && data.isNotEmpty()) return data
	if (data == null && body.trimStart().firstOrNull() in listOf('[', '{')) return body.encodeToByteArray()
	throw RendererError(Failure.FONT_UNREADABLE, FontReadFailure(url))
}

public typealias AssSubtitlesOptions = SubtitleOptions

public class SubtitleOptions(
	/** The limit when time windows fail. A track without windows may use more, as the device's memory allows. */
	public val wholeFileLimitBytes: Long = DEFAULT_WHOLE_FILE_LIMIT_BYTES,
	public val fonts: List<String> = emptyList(),
	public val fontFetchConcurrency: Int = 2,
) {
	init {
		require(fontFetchConcurrency > 0)
	}
}
