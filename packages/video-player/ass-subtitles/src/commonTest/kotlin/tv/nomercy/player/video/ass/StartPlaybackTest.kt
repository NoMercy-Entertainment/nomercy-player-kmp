// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ass

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.controllers.ComposedPlayer
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.SubtitlePayload
import tv.nomercy.player.core.events.SubtitlesPayload
import tv.nomercy.player.core.ports.BackendState
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.core.ports.FetchResponse
import tv.nomercy.player.core.ports.LoadOptions
import tv.nomercy.player.core.ports.MediaBackend
import tv.nomercy.player.core.ports.StringEventBus
import tv.nomercy.player.core.ports.SubtitleTrack
import tv.nomercy.player.video.item.VideoPlaylistItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StartPlaybackTest {
	private val film =
		object : VideoPlaylistItem {
			override val id = "film"
			override val url = SEGMENT
			override val title = "Blue Lake"
			override val durationSeconds = 60.0
			override val progress = null
			override val fontManifestUrl = MANIFEST
		}

	private val font = CompletableDeferred<Unit>()
	private val requests = mutableListOf<String>()

	private suspend fun answer(url: String): FetchResponse {
		requests += url
		return when (url) {
			SCRIPT -> FetchResponse(status = 200, body = RAIL_ASS)
			MANIFEST -> FetchResponse(status = 200, body = """[{"file":"sample.ttf"}]""")
			FONT -> {
				font.await()
				FetchResponse(status = 200, bytes = fontWithNames("Sample", "Sample"))
			}
			SEGMENT -> FetchResponse(status = 200, bytes = byteArrayOf(1))
			else -> error("Unexpected request $url")
		}
	}

	// line-start/start-fonts-before-video
	@Test
	fun theFirstSegmentAndFrameDoNotWaitForSubtitleFonts() =
		runTest {
			val backend = SegmentBackend(::answer)
			val player = ComposedPlayer(backend, scope = backgroundScope, fetcher = { url, _ -> answer(url) })
			val plugin = AssSubtitlesPlugin(RecordingRenderer())
			plugin.dispatcher = StandardTestDispatcher(testScheduler)
			player.setup()
			player.queue(listOf(film))
			player.addPlugin(plugin)
			val track = SubtitleTrack(id = "en", language = "en", label = "English", format = "ass", url = SCRIPT)
			player.emit(CoreEvents.Subtitles, SubtitlesPayload(tracks = listOf(track)))
			val frames = mutableListOf<Boolean>()
			player.on(CoreEvents.FirstFrame) { frames += font.isCompleted }

			try {
				player.emit(CoreEvents.Subtitle, SubtitlePayload(track = 0.0))
				testScheduler.runCurrent()
				assertTrue(FONT in requests, requests.toString())
				backgroundScope.launch { player.play() }
				testScheduler.runCurrent()

				assertTrue(SEGMENT in requests, requests.toString())
				assertFalse(font.isCompleted)
				assertEquals(listOf(false), frames)
			} finally {
				font.complete(Unit)
				testScheduler.runCurrent()
				plugin.dispose()
				testScheduler.runCurrent()
			}
		}

	private companion object {
		const val SCRIPT = "https://example.com/film/full.ass"
		const val MANIFEST = "https://example.com/film/fonts/fonts.json"
		const val FONT = "https://example.com/film/fonts/sample.ttf"
		const val SEGMENT = "https://example.com/film/first.ts"
	}
}

private class SegmentBackend(
	private val fetch: suspend (String) -> FetchResponse,
) : SilentSegmentControls() {
	private val bus = StringEventBus()
	override val reportsRenderedFirstFrame: Boolean = true

	override suspend fun load(
		url: String,
		opts: LoadOptions,
	) {
		bus.emit(CanonicalBackendEvent.LOAD_START)
		if (fetch(url).bytes == null) return
		bus.emit(CanonicalBackendEvent.LOADED_METADATA)
		bus.emit(CanonicalBackendEvent.CAN_PLAY)
		bus.emit(CanonicalBackendEvent.FIRST_FRAME_RENDERED)
	}

	override fun on(
		event: String,
		fn: (Any?) -> Unit,
	) = bus.on(event, fn)

	override fun off(
		event: String,
		fn: (Any?) -> Unit,
	) = bus.off(event, fn)

	override fun release() = bus.clear()

	override fun state() = BackendState.READY

	override suspend fun play() = bus.emit(CanonicalBackendEvent.PLAYING)

	override fun pause() = bus.emit(CanonicalBackendEvent.PAUSE)
}

private abstract class SilentSegmentControls : MediaBackend {
	override fun stop() = Unit

	override fun currentTime() = 0.0

	override fun currentTime(seconds: Double) = Unit

	override fun duration() = 60.0

	override fun volume() = 1f

	override fun volume(value: Float) = Unit

	override fun mute() = Unit

	override fun unmute() = Unit

	override fun playbackRate() = 1.0

	override fun playbackRate(rate: Double) = Unit
}
