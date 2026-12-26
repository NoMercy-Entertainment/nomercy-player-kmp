// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.music.gapless

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.core.player.RepeatState
import tv.nomercy.player.music.NMMusicPlayer
import kotlin.test.Test
import kotlin.test.assertEquals

/** The engine needs a moment to start the prepared track: what happens in that moment counts. */
class GaplessStartWindowTest {
	private suspend fun TestScope.startingRig(ids: List<String> = listOf("a", "b", "c", "d")): GaplessRig<SlotEngine> {
		val rig = preparingRig(ids = ids)
		rig.tickToRemaining(9.0)
		rig.engine.startGate = CompletableDeferred()
		rig.end()
		assertEquals(listOf("fade:0"), rig.engine.fades(), "precondition: b is starting")
		return rig
	}

	private fun GaplessRig<SlotEngine>.whileStarting(act: suspend NMMusicPlayer.() -> Unit) {
		scope.backgroundScope.launch { player.act() }
		settle()
		open(engine.startGate)
	}

	private fun GaplessRig<SlotEngine>.assertPlays(track: String) {
		assertEquals(listOf(track), engine.audible())
		assertEquals(track, player.item()?.id, "audio and cursor disagree")
		assertEquals(track, player.context.loadedItemId, "the media reads as stale")
		assertEquals(PlayState.PLAYING, player.playState())
	}

	@Test
	fun aStopStaysAStop() =
		runTest {
			val rig = startingRig()

			rig.whileStarting { stop() }

			assertEquals(emptyList(), rig.engine.audible())
			assertEquals(PlayState.STOPPED, rig.player.playState())
			assertEquals(emptyList(), rig.player.queue())
		}

	@Test
	fun aPickPlaysThePickedTrack() =
		runTest {
			val rig = startingRig()

			rig.whileStarting { item("d", true) }

			rig.assertPlays("d")
		}

	@Test
	fun aPauseLeavesTheNextTrackPausedAndReadyToPlay() =
		runTest {
			val rig = startingRig()

			rig.whileStarting { pause() }
			assertEquals(emptyList(), rig.engine.audible())
			assertEquals(PlayState.PAUSED, rig.player.playState())
			rig.player.play()
			rig.settle()

			rig.assertPlays("b")
		}

	@Test
	fun aQueueEditElsewhereLeavesTheStartingTrackAlone() =
		runTest {
			val rig = startingRig()

			rig.whileStarting { queueRemove("c") }

			assertEquals(listOf("secondary:b"), rig.engine.secondaries(), "the starting track was loaded again")
			assertEquals(listOf("load:a@0"), rig.engine.loads())
			rig.assertPlays("b")
		}

	@Test
	fun removingTheStartingTrackPlaysTheOneAfterIt() =
		runTest {
			val rig = startingRig()

			rig.whileStarting { queueRemove("b") }

			rig.assertPlays("c")
		}

	@Test
	fun removingTheLastTrackWhileItStartsExhaustsTheQueue() =
		runTest {
			val rig = startingRig(ids = listOf("a", "b"))
			var exhausted = 0
			rig.player.on(CoreEvents.QueueExhausted) { exhausted += 1 }

			rig.whileStarting { queueRemove("b") }

			assertEquals(1, exhausted)
			assertEquals(emptyList(), rig.engine.audible().filter { it == "b" })
		}

	@Test
	fun repeatOneRepeatsTheTrackThatEnded() =
		runTest {
			val rig = startingRig()

			rig.whileStarting { repeatState(RepeatState.ONE) }

			assertEquals(listOf("load:a@0", "load:a@0"), rig.engine.loads())
			rig.assertPlays("a")
		}

	@Test
	fun theEndIsAnnouncedAsOneMoveWhenTheStartIsDropped() =
		runTest {
			val rig = startingRig()
			var moves = 0
			rig.player.on(CoreEvents.BeforeNext) { moves += 1 }

			rig.whileStarting { queueRemove("b") }

			assertEquals(0, moves, "the move was announced before the start already")
		}
}
