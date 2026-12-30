// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.music.gapless

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.core.player.RepeatState
import tv.nomercy.player.music.queue.AutoAdvanceOptions
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class KnownSongBoundaryTest {
	// start/music-pause
	@Test
	fun pausingSilencesTheSongAndResumingKeepsTheSamePassage() =
		runTest {
			val rig = preparingRig()
			rig.tickToRemaining(145.5)
			rig.player.pause()
			rig.pass(5_000)
			assertEquals(emptyList(), rig.engine.audible())
			assertEquals(54.5, rig.player.time())
			rig.player.play()
			assertEquals(listOf("a"), rig.engine.audible())
			assertEquals(54.5, rig.engine.currentTime())
			assertEquals(listOf("load:a@0"), rig.engine.loads())
		}

	// queue/preload-fallback
	@Test
	fun selectingASongAfterPreparationFailedLoadsItAndMakesItAudible() =
		runTest {
			val rig = preparingRig()
			rig.engine.secondaryFailure = IllegalStateException("Standby unavailable")
			rig.tickToRemaining(9.0)
			assertEquals(listOf("secondary:b"), rig.engine.secondaries())
			rig.player.playItem("b")
			rig.settle()
			assertEquals("b", rig.player.item()?.id)
			assertEquals(listOf("b"), rig.engine.audible())
			assertEquals(listOf("load:a@0", "load:b@1"), rig.engine.loads())
		}

	// queue/cancel-advance
	@Test
	fun seekingBackWhileTheNextSongLoadsCancelsTheScheduledFade() =
		runTest {
			val options = AutoAdvanceOptions(crossfade = true, crossfadeDuration = 3.0)
			val rig = preparingRig(opts = options)
			val gate = CompletableDeferred<Unit>()
			rig.engine.secondaryGate = gate
			rig.tickToRemaining(2.5)
			assertEquals(listOf("secondary:b"), rig.engine.secondaries())
			rig.player.time(60.0)
			rig.tickToRemaining(140.0)
			rig.open(gate)
			rig.pass(10_000)
			assertEquals("a", rig.player.item()?.id)
			assertEquals(listOf("a"), rig.engine.audible())
			assertEquals(emptyList(), rig.engine.fades())
		}

	// queue/loop-seek
	@Test
	fun seekingToTheEndOfARepeatingSongPlaysItFromZero() =
		runTest {
			val rig = preparingRig()
			rig.player.repeatState(RepeatState.ONE)
			rig.tickToRemaining(50.0)
			val starts = mutableListOf<String?>()
			rig.player.on(CoreEvents.Playing) { starts += rig.player.item()?.id }
			rig.player.time(200.0)
			assertTrue(200.0 in rig.engine.seekedTo)
			rig.end()
			assertEquals("a", starts.single())
			assertEquals(listOf("a"), rig.engine.audible())
			assertEquals(listOf("load:a@0", "load:a@0"), rig.engine.loads())
			val restart = rig.engine.loadedOptions.last()
			assertEquals(0L, restart.startPositionMs)
			assertEquals(PlayState.PLAYING, rig.player.playState())
		}
}
