// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.music.gapless

import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.player.RepeatState
import kotlin.test.Test
import kotlin.test.assertEquals

class KnownRepeatCycleTest {
	// events-and-options/repeat-transition
	@Test
	fun repeatingTheSameTitleAnnouncesTheNextPlaybackCycle() =
		runTest {
			val rig = gaplessRig()
			rig.player.repeatState(RepeatState.ONE)
			val cycles = mutableListOf<String?>()
			rig.player.on(CoreEvents.MediaReady) { cycles += rig.player.item()?.id }

			rig.end()

			assertEquals(listOf("load:a@0", "load:a@0"), rig.engine.loads())
			assertEquals(listOf<String?>("a"), cycles)
		}
}
