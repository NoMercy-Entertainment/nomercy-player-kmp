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
import tv.nomercy.player.core.player.ActionSource
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.core.player.PlayerPhase
import tv.nomercy.player.core.player.RepeatState
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.music.MusicEvents
import tv.nomercy.player.music.queue.AutoAdvanceOptions
import tv.nomercy.player.music.queue.PlaylistGenerator
import kotlin.test.Test
import kotlin.test.assertEquals

/** Crossfade off: the next track waits in the second slot and starts at the end, without a load. */
class GaplessPreparedTest {
	private fun GaplessRig<SlotEngine>.assertStartedWithoutALoad(track: String) {
		assertEquals(listOf(track), engine.audible())
		assertEquals(1f, engine.current.gain)
		assertEquals(track, player.item()?.id, "audio and cursor disagree")
		assertEquals(PlayState.PLAYING, player.playState())
		assertEquals(PlayerPhase.PLAYING, player.context.phase)
		assertEquals(listOf("load:a@0"), engine.loads())
	}

	@Test
	fun theEndStartsThePreparedTrackWithoutALoad() =
		runTest {
			val rig = preparingRig()
			rig.tickToRemaining(9.0)
			assertEquals(listOf("a"), rig.engine.audible(), "the prepared track sounded early")

			rig.end()

			rig.assertStartedWithoutALoad("b")
			assertEquals(listOf("secondary:b"), rig.engine.secondaries())
		}

	@Test
	fun everyFollowingTrackIsPreparedToo() =
		runTest {
			val rig = preparingRig()
			rig.tickToRemaining(9.0)
			rig.end()
			rig.tickToRemaining(100.0)

			rig.tickToRemaining(9.0)
			rig.end()

			rig.assertStartedWithoutALoad("c")
		}

	@Test
	fun oneTrackIsPreparedOnceHoweverManyTicksArrive() =
		runTest {
			val rig = preparingRig()

			for (remaining in 9 downTo 1) rig.tickToRemaining(remaining.toDouble())

			assertEquals(listOf("secondary:b"), rig.engine.secondaries())
		}

	@Test
	fun aHostSeesTheSameEventsAsWithALoad() =
		runTest {
			val loading = preparingRig()
			val expected: List<String> = loading.recordAdvance()
			loading.end()
			val prepared = preparingRig()
			prepared.tickToRemaining(9.0)
			val seen: List<String> = prepared.recordAdvance()

			prepared.end()

			assertEquals(listOf("load:a@0", "load:b@1"), loading.engine.loads(), "precondition: this one loads")
			assertEquals(expected, seen)
			prepared.assertStartedWithoutALoad("b")
		}

	@Test
	fun aCleanAdvanceIsNoCrossfadeToAHost() =
		runTest {
			val rig = preparingRig()
			val fades: MutableList<String> = mutableListOf()
			rig.player.on(MusicEvents.CrossfadeStart) { fades += "start" }
			rig.player.on(MusicEvents.CrossfadeComplete) { fades += "complete" }

			rig.tickToRemaining(9.0)
			rig.end()

			rig.assertStartedWithoutALoad("b")
			assertEquals(emptyList(), fades)
		}

	// The only track of a queue on repeat ALL: the cursor does not move, so no item is announced.
	@Test
	fun aTrackThatWrapsOntoItselfSendsTheSameEventsAsWithALoad() =
		runTest {
			val loading = preparingRig(ids = listOf("a"))
			loading.player.repeatState(RepeatState.ALL)
			val expected: List<String> = loading.recordAdvance()
			loading.end()
			val prepared = preparingRig(ids = listOf("a"))
			prepared.player.repeatState(RepeatState.ALL)
			prepared.tickToRemaining(9.0)
			val seen: List<String> = prepared.recordAdvance()

			prepared.end()

			assertEquals(listOf("load:a@0", "load:a@0"), loading.engine.loads(), "precondition: this one loads")
			assertEquals(expected, seen)
			prepared.assertStartedWithoutALoad("a")
		}

	/** Position and length of the player each time it names a track. */
	private fun GaplessRig<*>.recordClock(): List<Pair<Double, Double>> {
		val clock: MutableList<Pair<Double, Double>> = mutableListOf()
		player.on(CoreEvents.Item) { clock += player.time() to player.duration() }
		return clock
	}

	@Test
	fun theNewTrackDoesNotInheritTheOldPositionOrLength() =
		runTest {
			val rig = preparingRig()
			rig.tickToRemaining(0.5)
			val clock: List<Pair<Double, Double>> = rig.recordClock()

			rig.end()

			rig.assertStartedWithoutALoad("b")
			assertEquals(listOf(0.0 to 0.0), clock)
		}

	@Test
	fun theNewTrackBringsItsOwnLength() =
		runTest {
			val rig = preparingRig()
			rig.engine.secondaryDuration = 180.0
			rig.tickToRemaining(9.0)
			val lengths: MutableList<Double> = mutableListOf()
			rig.player.on(CoreEvents.Duration) { lengths += it }

			rig.end()

			assertEquals(listOf(180.0), lengths)
			assertEquals(180.0, rig.player.duration())
		}

	@Test
	fun aTrackThatFadedInHasItsOwnPositionAndLength() =
		runTest {
			val rig = preparingRig(opts = AutoAdvanceOptions(crossfade = true, crossfadeDuration = 3.0))
			rig.engine.secondaryDuration = 180.0
			val clock: List<Pair<Double, Double>> = rig.recordClock()

			rig.tickToRemaining(2.5)
			rig.pass(TEN_SECONDS)

			assertEquals("b", rig.player.item()?.id)
			assertEquals(listOf(3.0 to 180.0), clock)
		}

	@Test
	fun theChosenSpeedGoesAlongToTheNextTrack() =
		runTest {
			val rig = preparingRig()
			rig.player.playbackRate(1.5)
			rig.tickToRemaining(9.0)

			rig.end()

			rig.assertStartedWithoutALoad("b")
			assertEquals(1.5, rig.engine.current.rate)
		}

	// mpv and the browser report a pause just before the end.
	@Test
	fun anEngineThatPausesItselfAtTheEndStillMovesOnWithoutALoad() =
		runTest {
			val rig = preparingRig()
			rig.tickToRemaining(9.0)

			rig.engine.fire(CanonicalBackendEvent.PAUSE)
			rig.end()

			rig.assertStartedWithoutALoad("b")
		}

	@Test
	fun aTrackThatIsNotReadyAtTheEndIsLoaded() =
		runTest {
			val rig = preparingRig()
			rig.tickToRemaining(9.0)
			rig.engine.secondaryIsReady = false

			rig.end()

			assertEquals(listOf("load:a@0", "load:b@1"), rig.engine.loads())
			assertEquals(listOf("b"), rig.engine.audible())
		}

	@Test
	fun aFailedPreparationLeavesThePlayingTrackAloneAndTheNextOneIsLoaded() =
		runTest {
			val rig = preparingRig()
			rig.engine.secondaryFailure = IllegalStateException("gone")
			rig.tickToRemaining(9.0)
			rig.tickToRemaining(5.0)
			assertEquals(listOf("a"), rig.engine.audible())
			assertEquals(PlayState.PLAYING, rig.player.playState())
			assertEquals(1, rig.engine.secondaries().size, "a failed preparation was tried again")

			rig.end()

			assertEquals(listOf("load:a@0", "load:b@1"), rig.engine.loads())
			assertEquals(listOf("b"), rig.engine.audible())
		}

	@Test
	fun aPreparationStillLoadingAtTheEndGivesWayToTheLoad() =
		runTest {
			val rig = preparingRig()
			rig.engine.secondaryGate = CompletableDeferred()
			rig.tickToRemaining(9.0)

			rig.end()
			rig.engine.secondaryGate?.complete(Unit)
			rig.settle()

			assertEquals(listOf("load:a@0", "load:b@1"), rig.engine.loads())
			assertEquals(listOf("b"), rig.engine.audible())
			assertEquals(emptyList(), rig.engine.fades())
		}

	@Test
	fun anEngineWithoutASecondSlotLoadsAsBefore() =
		runTest {
			val rig = preparingRig()
			rig.engine.crossfadeSupported = false
			rig.tickToRemaining(9.0)

			rig.end()

			assertEquals(emptyList(), rig.engine.secondaries())
			assertEquals(listOf("load:a@0", "load:b@1"), rig.engine.loads())
		}

	@Test
	fun aRefusedNextStartsNothing() =
		runTest {
			val rig = preparingRig()
			rig.player.on(CoreEvents.BeforeNext) { it.preventDefault() }
			var refusals = 0
			rig.player.on(CoreEvents.NextPrevented) { refusals += 1 }
			rig.tickToRemaining(9.0)

			rig.end()

			assertEquals(1, refusals)
			assertEquals("a", rig.player.item()?.id)
			assertEquals("a", rig.engine.current.track)
			assertEquals(listOf("load:a@0"), rig.engine.loads())
		}

	@Test
	fun aRefusedPlayLeavesThePreparedTrackSilent() =
		runTest {
			val rig = preparingRig()
			rig.player.on(CoreEvents.BeforePlay) { it.preventDefault() }
			// A passive Connect device refuses its own pause as well.
			rig.player.on(CoreEvents.BeforePause) { it.preventDefault() }
			rig.tickToRemaining(9.0)

			rig.end()

			assertEquals("b", rig.player.item()?.id)
			assertEquals(emptyList(), rig.engine.audible())
			assertEquals(PlayState.PAUSED, rig.player.playState())
		}

	@Test
	fun aGeneratorDecidesWhatIsPreparedAndPlayed() =
		runTest {
			val third =
				object : PlaylistGenerator {
					override val id: String = "third"

					override fun next(
						size: Int,
						currentIndex: Int,
					): Int = 2

					override fun previous(
						size: Int,
						currentIndex: Int,
					): Int? = null
				}
			val rig = preparingRig(opts = AutoAdvanceOptions(generator = third, prepareNext = true))
			rig.tickToRemaining(9.0)
			val seen: List<String> = rig.recordAdvance()

			rig.end()

			rig.assertStartedWithoutALoad("c")
			assertEquals(emptyList(), seen.filter { it.startsWith("beforeNext") }, "a pick is no next()")
			assertEquals(listOf("play:${ActionSource.AUTO_ADVANCE}"), seen.filter { it.startsWith("play:") })
		}

	@Test
	fun withoutTheOptionNothingIsLoadedBeforeTheEnd() =
		runTest {
			val rig = preparingRig(opts = AutoAdvanceOptions())
			rig.tickToRemaining(9.0)
			rig.player.queueRemove("c")
			rig.tickToRemaining(1.0)
			assertEquals(emptyList(), rig.engine.secondaries())
			assertEquals(listOf("load:a@0"), rig.engine.loads())

			rig.end()

			assertEquals(listOf("load:a@0", "load:b@1"), rig.engine.loads())
			assertEquals(emptyList(), rig.engine.fades())
			assertEquals(listOf("b"), rig.engine.audible())
		}

	// A file planned through crossfadeToSource() already waits in the second slot.
	@Test
	fun aPlannedSourceKeepsTheSecondSlot() =
		runTest {
			val rig = preparingRig()
			rig.planSource("file")

			rig.tickToRemaining(9.0)

			assertEquals(listOf("secondary:file"), rig.engine.secondaries())
		}

	private companion object {
		const val TEN_SECONDS = 10_000L
	}
}
