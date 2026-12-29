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

class MpvAudioAfterReleaseTest {
	@Test
	fun aReleasedAudioEngineBuildsNoSecondEngine() {
		var built = 0
		val audio =
			MpvAudioBackend {
				built++
				MpvVideoBackend(FakeLibMpv().library, witness = null)
			}

		audio.release()
		runBlocking { audio.loadSecondary("next.mp3") }

		assertEquals(1, built)
	}
}
