// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

class MpvAudioMuteTest {
	@Test
	fun muteSurvivesTheCrossfadeToTheStandbyHandle() {
		val fake = FakeLibMpv()
		val backend = MpvAudioBackend { MpvVideoBackend(fake.library) }

		try {
			runBlocking {
				backend.mute()
				backend.loadSecondary("http://192.0.2.1/next.mp3")
				backend.crossfade(10, CrossfadeCurve.EQUAL_POWER)
			}

			assertEquals(listOf("yes", "yes"), fake.lastValuePerHandle("mute").values.toList())
		} finally {
			backend.release()
		}
	}

	@Test
	fun aVolumeChangeWhileTheNextTrackWaitsIsTheVolumeItStartsAt() {
		val fake = FakeLibMpv()
		val backend = MpvAudioBackend { MpvVideoBackend(fake.library) }

		try {
			runBlocking {
				backend.volume(1f)
				backend.loadSecondary("http://192.0.2.1/next.mp3")
				backend.volume(0.5f)
				backend.crossfade(0, CrossfadeCurve.EQUAL_POWER)
			}

			assertEquals(0.5f, backend.volume())
		} finally {
			backend.release()
		}
	}
}
