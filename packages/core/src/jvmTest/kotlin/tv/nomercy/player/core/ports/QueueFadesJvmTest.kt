// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class QueueFadesJvmTest {
	// sound-queue/fade-volume-change-blocked
	@Test
	fun loweringTheVolumeDuringTheFadeAlsoLowersTheIncomingTrack() =
		runTest {
			val fake = FakeLibMpv()
			val backend = MpvAudioBackend { MpvVideoBackend(fake.library) }
			try {
				backend.volume(1f)
				backend.loadSecondary("https://example.com/next.mp3")
				val fade = launch { backend.crossfade(3_000, CrossfadeCurve.EQUAL_POWER) }
				testScheduler.advanceTimeBy(1_500)
				assertTrue(backend.secondaryGain() > 0.5f)
				backend.volume(0.25f)
				testScheduler.advanceTimeBy(100)
				assertTrue(backend.secondaryGain() in 0.01f..0.25f, "incoming gain was ${backend.secondaryGain()}")
				assertTrue(backend.volume() in 0.01f..0.25f, "outgoing gain was ${backend.volume()}")
				fade.join()
				assertEquals(0.25f, backend.volume())
			} finally {
				backend.release()
			}
		}

	// sound-queue/fade-loses-mute
	@Test
	fun neitherHandleUnmutesWhileTheIncomingGainRises() =
		runTest {
			val fake = FakeLibMpv()
			val backend = MpvAudioBackend { MpvVideoBackend(fake.library) }
			try {
				backend.volume(1f)
				backend.mute()
				backend.loadSecondary("https://example.com/next.mp3")
				val fade = launch { backend.crossfade(3_000, CrossfadeCurve.EQUAL_POWER) }
				testScheduler.advanceTimeBy(1_500)
				assertTrue(backend.secondaryGain() > 0f)
				assertEquals(listOf("yes", "yes"), fake.lastValuePerHandle("mute").values.toList())
				fade.join()
				assertTrue(fake.valuesOf("mute").all { it == "yes" })
			} finally {
				backend.release()
			}
		}
}
