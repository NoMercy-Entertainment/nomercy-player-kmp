// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import kotlinx.coroutines.runBlocking
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private val PLAYING_FLAC: Map<String, String> =
	mapOf(
		"aid" to "1",
		"track-list/count" to "1",
		"track-list/0/type" to "audio",
		"track-list/0/id" to "1",
		"track-list/0/codec" to "flac",
		"track-list/0/audio-channels" to "2",
		"track-list/0/demux-samplerate" to "96000",
		"track-list/0/selected" to "yes",
		"audio-params/format" to "s16",
	)

private const val WAIT_SECONDS: Long = 5L

class MpvAudioTrackTest {
	@Test
	fun theLanguageIsSetBeforeOpeningAndClearedForTheNextFile() =
		runBlocking {
			val engine = FakeLibMpv()
			val backend = MpvVideoBackend(engine.library)
			try {
				backend.load("first.mkv", LoadOptions(preferredAudioLanguage = "eng"))
				backend.load("second.mkv", LoadOptions())
				assertEquals(listOf<String?>("eng", ""), engine.languagesAtOpen)
			} finally {
				backend.release()
			}
		}

	@Test
	fun theTrackThatPlaysIsAnnounced() {
		val announced = CountDownLatch(1)
		val backend = MpvVideoBackend(FakeLibMpv(PLAYING_FLAC).library)
		backend.on(CanonicalBackendEvent.AUDIO_SELECTION_APPLIED) { announced.countDown() }

		val isHeard: Boolean = announced.await(WAIT_SECONDS, TimeUnit.SECONDS)
		backend.release()

		assertTrue(isHeard)
	}

	@Test
	fun theTrackOfTheNewHandleIsAnnouncedAfterAFade() =
		runBlocking {
			val mpv = FakeLibMpv()
			val backend = MpvAudioBackend { MpvVideoBackend(mpv.library) }
			var announced = 0
			backend.on(CanonicalBackendEvent.AUDIO_SELECTION_APPLIED) { announced++ }
			backend.loadSecondary("https://example.com/next.flac")

			backend.crossfade(0L, CrossfadeCurve.EQUAL_POWER)
			backend.release()

			assertTrue(announced > 0)
		}
}
