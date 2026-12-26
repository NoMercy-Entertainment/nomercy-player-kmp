// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.music.gapless

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.core.player.RepeatState
import tv.nomercy.player.core.player.ShuffleState
import tv.nomercy.player.music.queue.AutoAdvanceOptions
import tv.nomercy.player.music.queue.AutoAdvancePlugin
import tv.nomercy.player.testing.TestItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** Crossfade off: what happens to the prepared track when the user or the queue changes its mind. */
class GaplessPreparedDropTest {
	private suspend fun TestScope.preparedRig(ids: List<String> = listOf("a", "b", "c", "d")): GaplessRig<SlotEngine> {
		val rig = preparingRig(ids = ids)
		rig.tickToRemaining(9.0)
		return rig
	}

	private fun GaplessRig<SlotEngine>.assertPrepared(track: String) {
		assertEquals(track, engine.standby?.track)
		assertEquals(listOf("a"), engine.audible(), "preparing disturbed the playing track")
	}

	private fun GaplessRig<SlotEngine>.assertEndsInto(track: String) {
		val loads: List<String> = engine.loads()
		end()
		assertEquals(listOf(track), engine.audible())
		assertEquals(track, player.item()?.id, "audio and cursor disagree")
		assertEquals(loads, engine.loads(), "the track was loaded again")
	}

	private fun GaplessRig<SlotEngine>.preparedSlot(): SlotEngine.Slot =
		assertNotNull(engine.standby, "precondition: a track is prepared")

	@Test
	fun aTrackInsertedNextReplacesThePreparedOne() =
		runTest {
			val rig = preparedRig()

			rig.player.queueInsert(listOf(TestItem("x")), 1)
			rig.settle()

			rig.assertPrepared("x")
			rig.assertEndsInto("x")
		}

	@Test
	fun removingThePreparedTrackPreparesTheOneAfterIt() =
		runTest {
			val rig = preparedRig()

			rig.player.queueRemove("b")
			rig.settle()

			rig.assertPrepared("c")
			rig.assertEndsInto("c")
		}

	@Test
	fun removingTheOnlyNextTrackLeavesNothingPrepared() =
		runTest {
			val rig = preparedRig(ids = listOf("a", "b"))
			val second: SlotEngine.Slot = rig.preparedSlot()

			rig.player.queueRemove("b")
			rig.settle()

			assertEquals(true, second.released)
			assertNull(rig.engine.standby)
		}

	@Test
	fun aTrackAddedAfterTheLastOneIsStillPrepared() =
		runTest {
			val rig = preparedRig(ids = listOf("a"))

			rig.player.queueAppend(listOf(TestItem("x")))
			rig.settle()

			rig.assertPrepared("x")
			rig.assertEndsInto("x")
		}

	@Test
	fun anEditFurtherDownTheQueueLoadsNothingAgain() =
		runTest {
			val rig = preparedRig()

			rig.player.queueRemove("d")
			rig.settle()

			assertEquals(listOf("secondary:b"), rig.engine.secondaries())
			rig.assertEndsInto("b")
		}

	@Test
	fun shufflePreparesTheNewNextTrack() =
		runTest {
			val rig = preparedRig(ids = ('a'..'z').map { it.toString() })
			do {
				rig.player.shuffleState(ShuffleState.OFF)
				rig.player.shuffleState(ShuffleState.ON)
				rig.settle()
			} while (rig.player.peekNext() == null)
			val next: String = assertNotNull(rig.player.peekNext()?.id)

			rig.assertPrepared(next)
			rig.assertEndsInto(next)
		}

	@Test
	fun repeatOneDropsThePreparedTrackAndRepeats() =
		runTest {
			val rig = preparedRig()
			val second: SlotEngine.Slot = rig.preparedSlot()

			rig.player.repeatState(RepeatState.ONE)
			rig.settle()
			assertEquals(true, second.released)
			rig.end()

			assertEquals(listOf("load:a@0", "load:a@0"), rig.engine.loads())
			assertEquals(listOf("a"), rig.engine.audible())
		}

	@Test
	fun leavingRepeatOnePreparesTheNextTrackAgain() =
		runTest {
			val rig = preparedRig()
			rig.player.repeatState(RepeatState.ONE)
			rig.settle()

			rig.player.repeatState(RepeatState.OFF)
			rig.settle()

			rig.assertPrepared("b")
			rig.assertEndsInto("b")
		}

	@Test
	fun repeatAllWrapsToTheFirstTrackWithoutALoad() =
		runTest {
			val rig = preparingRig(ids = listOf("a", "b"), start = "b")
			rig.player.repeatState(RepeatState.ALL)
			rig.tickToRemaining(9.0)

			rig.assertEndsInto("a")
			assertEquals(0, rig.player.index())
		}

	@Test
	fun leavingRepeatAllOnTheLastTrackDropsTheWrap() =
		runTest {
			val rig = preparingRig(ids = listOf("a", "b"), start = "b")
			rig.player.repeatState(RepeatState.ALL)
			rig.tickToRemaining(9.0)
			val second: SlotEngine.Slot = rig.preparedSlot()

			rig.player.repeatState(RepeatState.OFF)
			rig.settle()

			assertEquals(true, second.released)
			assertNull(rig.engine.standby)
		}

	@Test
	fun aTrackQueuedTwiceLandsOnTheCopyThatFollows() =
		runTest {
			val rig = preparedRig(ids = listOf("a", "a", "b"))
			rig.assertEndsInto("a")
			assertEquals(1, rig.player.index())
			rig.tickToRemaining(100.0)
			rig.tickToRemaining(9.0)

			rig.assertEndsInto("b")
			assertEquals(2, rig.player.index())
		}

	@Test
	fun pickingAnotherTrackDropsThePreparedOne() =
		runTest {
			val rig = preparedRig()
			val second: SlotEngine.Slot = rig.preparedSlot()

			rig.player.item("d", true)
			rig.settle()

			assertEquals(true, second.released)
			assertEquals(listOf("d"), rig.engine.audible())
		}

	@Test
	fun aUserNextDropsThePreparedTrackAndLoads() =
		runTest {
			val rig = preparedRig()
			val second: SlotEngine.Slot = rig.preparedSlot()

			rig.player.next()
			rig.settle()

			assertEquals(true, second.released)
			assertEquals(listOf("b"), rig.engine.audible())
			assertEquals(1, rig.player.index())
		}

	@Test
	fun stopReleasesThePreparedTrack() =
		runTest {
			val rig = preparedRig()
			val second: SlotEngine.Slot = rig.preparedSlot()

			rig.player.stop()
			rig.settle()

			assertEquals(true, second.released)
			assertEquals(emptyList(), rig.engine.audible())
		}

	@Test
	fun disposeReleasesThePreparedTrack() =
		runTest {
			val rig = preparedRig()
			val second: SlotEngine.Slot = rig.preparedSlot()

			rig.player.dispose()

			assertEquals(true, second.released)
		}

	@Test
	fun removingThePluginReleasesThePreparedTrack() =
		runTest {
			val rig = preparedRig()
			val second: SlotEngine.Slot = rig.preparedSlot()

			rig.player.removePluginById(AutoAdvancePlugin.Manifest.id)

			assertEquals(true, second.released)
		}

	@Test
	fun switchingCrossfadeOnDropsThePreparedTrackAndFades() =
		runTest {
			val rig = preparedRig()
			val second: SlotEngine.Slot = rig.preparedSlot()

			rig.plugin?.configure(AutoAdvanceOptions(crossfade = true, crossfadeDuration = 3.0))
			rig.settle()
			assertEquals(true, second.released)
			rig.tickToRemaining(2.5)
			rig.pass(TEN_SECONDS)

			assertEquals(listOf("fade:3000"), rig.engine.fades())
			assertEquals(listOf("b"), rig.engine.audible())
		}

	@Test
	fun switchingCrossfadeOffInsideTheWindowPreparesTheNextTrack() =
		runTest {
			val on = AutoAdvanceOptions(crossfade = true, crossfadeDuration = 3.0, prepareNext = true)
			val rig = preparingRig(opts = on)
			rig.tickToRemaining(9.0)

			rig.plugin?.configure(on.copy(crossfade = false))
			rig.tickToRemaining(2.5)

			rig.assertPrepared("b")
			rig.assertEndsInto("b")
		}

	@Test
	fun aPauseKeepsThePreparedTrackSilentAndReady() =
		runTest {
			val rig = preparedRig()

			rig.player.pause()
			rig.pass(TEN_SECONDS)
			assertEquals(emptyList(), rig.engine.audible(), "the prepared track started on a paused player")
			rig.player.play()
			rig.settle()

			assertEquals(listOf("secondary:b"), rig.engine.secondaries())
			rig.assertEndsInto("b")
		}

	@Test
	fun aPausedPlayerThatIsSeekedToItsEndLoadsAndPlaysTheNextTrack() =
		runTest {
			val rig = preparedRig()
			assertEquals("b", rig.preparedSlot().track)
			rig.player.pause()
			rig.player.time(200.0)

			rig.end()

			assertEquals(emptyList(), rig.engine.fades(), "the second slot started on a paused player")
			assertEquals(listOf("load:a@0", "load:b@1"), rig.engine.loads())
			assertEquals(listOf("b"), rig.engine.audible())
			assertEquals(PlayState.PLAYING, rig.player.playState())
		}

	// The option is off, so an edit of the options inside the window arms nothing.
	@Test
	fun withoutPreparingCrossfadeSwitchedOnInsideTheWindowWaitsForTheNextTrack() =
		runTest {
			val rig = preparingRig(opts = AutoAdvanceOptions())
			rig.tickToRemaining(9.0)

			rig.plugin?.configure(AutoAdvanceOptions(crossfade = true, crossfadeDuration = 3.0))
			rig.tickToRemaining(2.5)
			rig.pass(TEN_SECONDS)
			assertEquals(emptyList(), rig.engine.fades())
			rig.end()

			assertEquals(listOf("load:a@0", "load:b@1"), rig.engine.loads())
			assertEquals(listOf("b"), rig.engine.audible())
		}

	@Test
	fun withoutPreparingCrossfadeSwitchedOffInsideTheWindowLoadsAtTheEnd() =
		runTest {
			val on = AutoAdvanceOptions(crossfade = true, crossfadeDuration = 3.0)
			val rig = preparingRig(opts = on)
			rig.tickToRemaining(9.0)

			rig.plugin?.configure(AutoAdvanceOptions())
			rig.tickToRemaining(2.5)
			rig.end()

			assertEquals(emptyList(), rig.engine.secondaries())
			assertEquals(listOf("load:a@0", "load:b@1"), rig.engine.loads())
		}

	@Test
	fun withoutPreparingRepeatOneEndsTheWindowForGood() =
		runTest {
			val on = AutoAdvanceOptions(crossfade = true, crossfadeDuration = 3.0)
			val rig = preparingRig(opts = on)
			rig.tickToRemaining(9.0)
			rig.plugin?.configure(AutoAdvanceOptions())
			rig.player.repeatState(RepeatState.ONE)
			rig.player.repeatState(RepeatState.OFF)

			rig.plugin?.configure(on)
			rig.tickToRemaining(2.5)
			rig.pass(TEN_SECONDS)

			assertEquals(emptyList(), rig.engine.fades())
		}

	// The second track of two edits waits for the load of the first: the slot ends on the latest answer.
	@Test
	fun anEditWhileThePreparationLoadsStartsTheNextLoadAfterIt() =
		runTest {
			val rig = preparingRig()
			val gate: CompletableDeferred<Unit> = CompletableDeferred()
			rig.engine.secondaryGate = gate
			rig.tickToRemaining(9.0)

			rig.player.queueInsert(listOf(TestItem("x")), 1)
			rig.settle()
			assertEquals(listOf("secondary:b"), rig.engine.secondaries(), "two loads ran in one slot")
			rig.open(gate)

			assertEquals(listOf("secondary:b", "secondary:x"), rig.engine.secondaries())
			rig.assertPrepared("x")
			rig.assertEndsInto("x")
		}

	@Test
	fun aSeekBackKeepsThePreparedTrackForTheNextEnd() =
		runTest {
			val rig = preparedRig()

			rig.player.time(60.0)
			rig.tickToRemaining(140.0)
			rig.tickToRemaining(9.0)

			assertEquals(listOf("secondary:b"), rig.engine.secondaries())
			rig.assertEndsInto("b")
		}

	private companion object {
		const val TEN_SECONDS = 10_000L
	}
}
