// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.subtitles

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.controllers.StreamRecovery
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.PlayerErrorEvent
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.core.ports.FetchResponse
import tv.nomercy.player.core.ports.Fetcher
import tv.nomercy.player.core.ports.SubtitleTrack
import tv.nomercy.player.testing.FakeFetcher
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class KnownSubtitleDownloadTest {
	// subtitles/lazy, subtitles/unselected
	@Test
	fun onlyTheChosenFileIsRequestedAndOnlyAfterSelection() =
		runTest {
			val fetcher = FakeFetcher().respondWith(body = DIALOGUE)
			val playback = CaptionPlayback(this, fetcher)
			playback.start()
			playback.at(1.0)
			assertEquals(2, playback.player.subtitles().size)
			assertTrue(fetcher.calls.isEmpty())
			playback.select()
			assertEquals(listOf(WAIT), playback.at(1.5))
			assertEquals(listOf(captions.url), fetcher.calls.map { it.url })
		}

	// subtitles/optional-failure, subtitles/load-failure
	@Test
	fun missingAndBrokenCaptionsWarnWithTheirTrackWhileTheFilmKeepsMoving() =
		runTest {
			val failures =
				mapOf(
					404 to "subtitle:sidecar-load-failed",
					200 to "subtitle:sidecar-parse-failed",
				)
			for ((status, code) in failures) {
				val fetcher = FakeFetcher().respondWith(status = status, body = "<html>Unavailable</html>")
				val playback = CaptionPlayback(this, fetcher)
				val warnings = mutableListOf<PlayerErrorEvent>()
				val times = mutableListOf<Double>()
				playback.start()
				playback.player.on(CoreEvents.Warning) { warnings += it }
				playback.player.on(CoreEvents.Time) { times += it.time }
				playback.at(1.0)
				playback.select()
				val warning = warnings.single()
				assertEquals(code, warning.code)
				if (status == 404) assertEquals(status, warning.context["httpStatus"])
				assertEquals(captions.url, warning.context["url"])
				assertEquals(captions.language, warning.context["language"])
				assertEquals(emptyList(), playback.at(2.0))
				assertEquals(listOf(1.0, 2.0), times)
				assertEquals(PlayState.PLAYING, playback.player.playState())
			}
		}

	// subtitles/remove-in-flight
	@Test
	fun aLateAnswerCannotDrawAfterTheTrackWasRemoved() =
		runTest {
			var pending: Continuation<FetchResponse>? = null
			val playback = CaptionPlayback(this, Fetcher { _, _ -> suspendCoroutine { pending = it } })
			playback.start()
			playback.select()
			assertEquals(captions, playback.player.subtitle())
			playback.player.removeSubtitleTrack(captions.id)
			assertFalse(captions in playback.player.subtitles())
			assertNotNull(pending).resume(FetchResponse(status = 200, body = DIALOGUE))
			playback.drain()
			assertNull(playback.player.subtitle())
			assertEquals(emptyList(), playback.at(1.5))
		}

	// subtitles/return-track
	@Test
	fun aFileThatCannotReloadStillHasItsCuesAfterStreamedCaptions() =
		runTest {
			val fetcher = FakeFetcher().respondWith(body = DIALOGUE).respondWith(status = 410)
			val playback = CaptionPlayback(this, fetcher)
			val stream = SubtitleTrack("stream", "de", "German")
			playback.backend.subtitleTracks = listOf(stream)
			playback.start()
			playback.select()
			assertEquals(listOf(WAIT), playback.at(1.5))
			playback.select(stream)
			assertEquals(stream, playback.player.subtitle())
			playback.at(3.0)
			playback.select()
			assertEquals(listOf(GO), playback.at(3.5))
		}

	// subtitles/reattach
	@OptIn(ExperimentalCoroutinesApi::class)
	@Test
	fun aStreamReconnectKeepsTheFileAndItsOnOrOffState() =
		runTest {
			for (choice in listOf(captions, null)) {
				val fetcher = FakeFetcher().respondWith(body = DIALOGUE).respondWith(body = DIALOGUE)
				val playback = CaptionPlayback(this, fetcher)
				playback.start()
				playback.select(choice)
				val expected = if (choice == null) emptyList() else listOf(WAIT)
				assertEquals(expected, playback.at(1.0))
				val stream = playback.streams.single()
				playback.backend.fire(CanonicalBackendEvent.ERROR, "ERROR_CODE_IO_NETWORK_CONNECTION_FAILED")
				testScheduler.advanceTimeBy(StreamRecovery.FIRST_RETRY_DELAY_MS + 1)
				playback.drain()
				assertEquals(listOf(stream, stream), playback.streams)
				assertTrue(captions in playback.player.subtitles())
				assertEquals(choice, playback.player.subtitle())
				val after = if (choice == null) emptyList() else listOf(GO)
				assertEquals(after, playback.at(3.5))
			}
		}
}
