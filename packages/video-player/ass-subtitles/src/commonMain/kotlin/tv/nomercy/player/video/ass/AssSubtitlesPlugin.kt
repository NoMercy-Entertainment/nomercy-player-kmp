// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ass

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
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
import tv.nomercy.player.core.ports.PlatformContext
import tv.nomercy.player.core.ports.SubtitleTrack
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

	/** Called on the subtitle worker after a track or font change, including while paused. */
	@kotlin.concurrent.Volatile
	public var onFrameInvalidated: (() -> Unit)? = null

	internal var dispatcher: CoroutineDispatcher = Dispatchers.Default.limitedParallelism(1)
	private val worker by lazy { CoroutineScope(SupervisorJob() + dispatcher) }
	private var loading: Job? = null
	internal val changes: TrackChanges = TrackChanges()

	@kotlin.concurrent.Volatile
	private var disposed = false
	private var unsubscribe: (() -> Unit)? = null
	private val engine =
		LibassEngine(renderer, cache, options) { url, kind ->
			val response = fetch(url)
			check(response.status in 200..299) { "HTTP ${response.status}" }
			response.bytes ?: run {
				if (kind == AssetKind.Font && response.body.trimStart().firstOrNull() !in listOf('[', '{')) {
					throw RendererError(Failure.FONT_UNREADABLE)
				}
				response.body.encodeToByteArray()
			}
		}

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
		unsubscribe =
			engine.on { error ->
				val failure = error.failure
				report(failure.code, failure.suggestion, Severity.fromToken(failure.severity), error)
			}
		// A list update only changes how the next selection index resolves.
		// Core sends the active selection after adopting each item's files.
		on(CoreEvents.Subtitles) { payload ->
			available = payload.tracks.filterIsInstance<SubtitleTrack>()
		}
		on(CoreEvents.Subtitle) { payload ->
			select(payload.track?.let { available.getOrNull(it.toInt()) ?: selectedSubtitle() })
		}
		selectedSubtitle()?.let(::select)
	}

	private fun select(track: SubtitleTrack?) {
		if (disposed) return
		val url = track?.url?.takeIf { isStyledSubtitle(track.format, it) }
		if (url != null && url == exhausted) return
		exhausted = null
		val selection = url?.let { Selection(it, itemFonts()) }
		if (current == selection) return
		current = selection
		loading?.cancel()
		loading =
			worker.launch {
				if (selection == null) clearRenderer() else install(selection)
			}
	}

	private fun itemFonts(): FontSources {
		val entry = item() as? VideoPlaylistItem
		return FontSources(entry?.fontManifestUrl, entry?.fontUrls.orEmpty())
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
		withContext(dispatcher) { clearRenderer() }
	}

	public suspend fun load(
		subtitleUrl: String,
		fontManifestUrl: String?,
	): Boolean {
		if (disposed || subtitleUrl == exhausted) return false
		exhausted = null
		val selection = Selection(subtitleUrl, FontSources(fontManifestUrl))
		current = selection
		loading?.cancel()
		return withContext(dispatcher) { install(selection) }
	}

	private suspend fun install(selection: Selection): Boolean {
		if (current != selection || disposed) return false
		return changes.during {
			try {
				engine.loadTrack(TrackInput(selection.url, TrackSource.Url(selection.url), selection.fonts))
				true
			} catch (error: RendererError) {
				if (current == selection) giveUp(selection, error.failure)
				false
			} finally {
				val replaced = current?.let { it.url != selection.url } ?: false
				if (!disposed && !replaced) onFrameInvalidated?.invoke()
			}
		}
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

private data class Selection(
	val url: String,
	val fonts: FontSources,
)

public class SubtitleOptions
