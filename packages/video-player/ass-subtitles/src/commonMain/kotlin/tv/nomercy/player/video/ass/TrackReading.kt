// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ass

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import tv.nomercy.libass.Failure
import tv.nomercy.libass.FontSources
import tv.nomercy.libass.LibassEngine
import tv.nomercy.libass.RendererError
import tv.nomercy.libass.TrackEvent
import tv.nomercy.libass.TrackInput
import tv.nomercy.libass.TrackSource
import tv.nomercy.player.core.ports.FetchResponse

private const val MILLIS_PER_SECOND = 1_000.0
private const val HTTP_OK_FIRST = 200
private const val HTTP_OK_LAST = 299

internal data class Selection(
	val url: String,
	val fonts: FontSources,
	val windows: String?,
)

internal fun FetchResponse.requireOk(): FetchResponse {
	check(status in HTTP_OK_FIRST..HTTP_OK_LAST) { "HTTP $status" }
	return this
}

/** What the reading needs from the plugin that selected the track. */
internal interface ReadingPorts {
	val scope: CoroutineScope

	suspend fun fetch(url: String): FetchResponse

	/** False once another track was selected or the plugin is gone. */
	fun selected(selection: Selection): Boolean

	fun shown()

	/** Reads the selected track again, now as a whole file. */
	fun reload(selection: Selection)

	/** No subtitle is shown any more. */
	fun drop(failure: Failure?)
}

/** Puts a selected subtitle into the engine: whole, or in time windows. */
internal class TrackReading(
	private val engine: LibassEngine,
	private val changes: TrackChanges,
	private val whole: WholeFileFallback,
	private val ports: ReadingPorts,
) {
	@kotlin.concurrent.Volatile
	private var feed: SubtitleWindows? = null

	@kotlin.concurrent.Volatile
	private var positionMs = 0L

	/** True when the engine holds [selection]. Throws [RendererError] when a whole file cannot be loaded. */
	suspend fun load(selection: Selection): Boolean {
		close()
		val windows = selection.windows?.takeUnless { whole.has(selection.url) }
		return if (windows == null) loadWhole(selection) else openWindows(selection, windows)
	}

	fun moved(
		seconds: Double,
		seek: Boolean,
	) {
		val at = (seconds * MILLIS_PER_SECOND).toLong()
		positionMs = at
		val reading = feed ?: return
		ports.scope.launch { if (seek) reading.seek(at) else reading.time(at) }
	}

	/** Stops asking for windows. Safe from any thread. */
	fun close() {
		feed?.close()
		feed = null
	}

	/** Another item: its position starts at zero and every file may be asked in windows again. */
	fun newItem() {
		positionMs = 0
		ports.scope.launch { whole.clear() }
	}

	private suspend fun loadWhole(selection: Selection): Boolean {
		val result = engine.loadTrack(TrackInput(selection.url, TrackSource.Url(selection.url), selection.fonts))
		// Native libass accepts a header even when every dialogue line is damaged.
		if (result.events > 0) return true
		if (!ports.selected(selection)) return false
		return drop(Failure.TRACK_INVALID)
	}

	private suspend fun openWindows(
		selection: Selection,
		windows: String,
	): Boolean {
		val reading = SubtitleWindows(ports.scope, EngineWindows(selection, windows))
		feed = reading
		try {
			reading.start(positionMs)
		} catch (error: CancellationException) {
			throw error
		} catch (
			@Suppress("TooGenericExceptionCaught") error: Exception,
		) {
			return withoutWindows(selection, error, reading.fileBytes)
		}
		// The position may have moved while the first window was read.
		reading.time(positionMs)
		return true
	}

	/** The windows never opened: the whole file if it may be read, else no subtitle. */
	private suspend fun withoutWindows(
		selection: Selection,
		error: Exception,
		fileBytes: Long?,
	): Boolean {
		val superseded = error is RendererError && error.failure == Failure.TRACK_SUPERSEDED
		if (superseded || !ports.selected(selection)) return false
		close()
		if (whole.take(selection.url, error, fileBytes)) return loadWhole(selection)
		return drop(null)
	}

	private suspend fun drop(failure: Failure?): Boolean {
		engine.clearTrack()
		ports.drop(failure)
		return false
	}

	/** One selected track's windows, fed into the engine. */
	private inner class EngineWindows(
		private val selection: Selection,
		private val windows: String,
	) : WindowPorts {
		private var refused = false

		override suspend fun read(fromMs: Long?): String {
			val separator = if ('?' in windows) '&' else '?'
			val url = if (fromMs == null) windows else "$windows${separator}from=$fromMs"
			val response = ports.fetch(url).requireOk()
			return response.bytes?.decodeToString() ?: response.body
		}

		override suspend fun open(header: String) {
			changes.during {
				engine.loadTrack(TrackInput(selection.url, TrackSource.Header(header), selection.fonts))
			}
		}

		override suspend fun add(events: List<TrackEvent>): Unit = engine.addEvents(events)

		override suspend fun dropBefore(positionMs: Long): Unit = engine.dropEventsBefore(positionMs)

		override suspend fun clear(): Unit = engine.clearEvents()

		override fun shown(): Unit = ports.shown()

		// A window that fails during playback. Over the limit, the held lines stay and it keeps asking.
		override fun failed(error: Exception) {
			if (refused || !ports.selected(selection)) return
			refused = !whole.take(selection.url, error, feed?.fileBytes)
			if (!refused) ports.reload(selection)
		}
	}
}
