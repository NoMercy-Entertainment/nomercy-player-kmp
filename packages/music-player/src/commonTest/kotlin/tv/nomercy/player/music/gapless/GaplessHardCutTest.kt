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
import tv.nomercy.player.core.controllers.AuthController
import tv.nomercy.player.core.errors.CoreErrorCodes
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.media.PlaylistItem
import tv.nomercy.player.core.player.ActionOptions
import tv.nomercy.player.core.player.ActionSource
import tv.nomercy.player.core.player.RepeatState
import tv.nomercy.player.core.player.ShuffleState
import tv.nomercy.player.core.ports.EngineFailure
import tv.nomercy.player.core.ports.PreloadAsset
import tv.nomercy.player.core.ports.PreloadContext
import tv.nomercy.player.core.ports.PreloadStrategy
import tv.nomercy.player.music.queue.AutoAdvanceOptions
import tv.nomercy.player.music.queue.PlaylistGenerator
import tv.nomercy.player.testing.TestItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Plain gapless, no skip involved: scenario groups A (hard cut) and C (queue edges).
 * The real NMMusicPlayer, the real AutoAdvancePlugin, a scripted engine.
 */
class GaplessHardCutTest {
	// A real shuffle can leave the playing track in place or put it last, and then there is nothing to test.
	private suspend fun GaplessRig<*>.shuffleToAnotherPlaceWithANextTrack() {
		val before: Int = player.index()
		do {
			player.shuffleState(ShuffleState.OFF)
			player.shuffleState(ShuffleState.ON)
			settle()
		} while (player.index() == before || player.peekNext() == null)
	}

	// A1: the track ends, the next one exists. The cursor moves before the media loads.
	@Test
	fun a1_endedMovesTheCursorThenLoadsTheNextTrack() =
		runTest {
			val rig = gaplessRig()

			rig.end()

			assertEquals(1, rig.player.index())
			assertEquals("load:b@1", rig.engine.loads().last(), "the load ran before the cursor moved")
		}

	// A2 / F5: the option fetches what the host's strategy names, and only that.
	@Test
	fun a2_thePreloadOptionAsksTheHostStrategyForTheNextTrack() =
		runTest {
			val rig = gaplessRig(opts = AutoAdvanceOptions(preloadNextOnEnding = true))
			val asked: MutableList<String> = mutableListOf()
			rig.player.setPreloadStrategy(
				object : PreloadStrategy {
					override fun shouldPreload(context: PreloadContext): Boolean = false

					override fun assetsToPreload(item: PlaylistItem): List<PreloadAsset> {
						asked += item.id
						return listOf(PreloadAsset(item.url, "media"))
					}

					override fun cancel() = Unit
				},
			)

			rig.tickToRemaining(9.0)

			assertEquals(listOf("b"), asked)
		}

	// A2 / F5: with the default strategy the option warms nothing; the next track loads at the cut.
	@Test
	fun a2_theDefaultStrategyNamesNothingToWarm() =
		runTest {
			val rig = gaplessRig(opts = AutoAdvanceOptions(preloadNextOnEnding = true))
			val named: MutableList<Int> = mutableListOf()
			rig.player.on(CoreEvents.PreloadStart) { named += it.assets.size }

			rig.tickToRemaining(9.0)

			assertTrue(named.isNotEmpty() && named.all { it == 0 }, "assets named: $named")
			assertEquals(listOf("load:a@0"), rig.engine.loads())
		}

	// A3: between the cursor move and the new mount, the old engine position is not the new track's position.
	@Test
	fun a3_staleOldPositionIsNotReportedAsTheNewTrack() =
		runTest {
			val rig = gaplessRig()
			rig.engine.loadGate = CompletableDeferred()
			val times: MutableList<Double> = mutableListOf()
			rig.player.on(CoreEvents.Time) { times += it.time }
			rig.tickToRemaining(0.5)
			val before: Int = times.size

			rig.end()
			rig.engine.tick(199.9, 200.0)
			rig.settle()

			assertEquals(1, rig.player.index())
			assertEquals(before, times.size, "the outgoing track's last position was published for the incoming one")
			rig.engine.loadGate?.complete(Unit)
			rig.settle()
			rig.engine.tick(1.0, 180.0)
			rig.settle()
			assertEquals(before + 1, times.size, "positions of the new track must flow once it is mounted")
		}

	// A4: the next track is gone (404): skip to the one after.
	@Test
	fun a4_aMissingNextTrackIsSkipped() =
		runTest {
			val rig = gaplessRig()
			rig.engine.failures["b"] = ArrayDeque(listOf(EngineFailure(CoreErrorCodes.MEDIA_ABSENT, 404)))
			val skipped: MutableList<String> = mutableListOf()
			rig.player.on(CoreEvents.ItemSkipped) { skipped += it.item.id }

			rig.end()

			assertEquals(listOf("b"), skipped)
			assertEquals(2, rig.player.index())
			assertEquals("load:c@2", rig.engine.loads().last())
		}

	@Test
	fun a4_aRunOfMissingTracksEndsInsteadOfLooping() =
		runTest {
			val rig = gaplessRig()
			rig.engine.failures["b"] = ArrayDeque(listOf(EngineFailure(CoreErrorCodes.MEDIA_ABSENT, 404)))
			rig.engine.failures["c"] = ArrayDeque(listOf(EngineFailure(CoreErrorCodes.MEDIA_ABSENT, 404)))
			var exhausted = 0
			rig.player.on(CoreEvents.QueueExhausted) { exhausted += 1 }

			rig.end()

			assertEquals(1, exhausted)
			assertEquals(listOf("load:a@0", "load:b@1", "load:c@2"), rig.engine.loads())
		}

	// A5: 401 on the next track: refresh the token, retry once.
	@Test
	fun a5_anExpiredTokenIsRefreshedAndTheNextTrackRetried() =
		runTest {
			val rig = gaplessRig()
			var refreshes = 0
			rig.player.auth(
				object : AuthController() {
					override suspend fun refresh(): Boolean {
						refreshes += 1
						return true
					}
				},
			)
			rig.engine.failures["b"] = ArrayDeque(listOf(EngineFailure(CoreErrorCodes.UNAUTHENTICATED, 401)))

			rig.end()

			assertEquals(1, refreshes)
			assertEquals(listOf("load:a@0", "load:b@1", "load:b@1"), rig.engine.loads())
		}

	// A6: a server error on the next track is fatal by design.
	@Test
	fun a6_aServerErrorOnTheNextTrackStopsPlayback() =
		runTest {
			val rig = gaplessRig()
			rig.engine.failures["b"] = ArrayDeque(listOf(EngineFailure(CoreErrorCodes.SERVER_ERROR, 500)))
			val fatals: MutableList<String> = mutableListOf()
			rig.player.on(CoreEvents.Fatal) { fatals += it.code }

			rig.end()

			assertEquals(1, fatals.size)
			assertEquals(listOf("load:a@0", "load:b@1"), rig.engine.loads(), "the track after b must not be tried")
		}

	// A7: a settings change must not leave an instant with no advance listener.
	@Test
	fun a7_aTrackEndingRightAfterASettingsChangeStillAdvances() =
		runTest {
			val rig = gaplessRig()

			rig.plugin?.configure(AutoAdvanceOptions(crossfade = true, crossfadeDuration = 3.0))
			rig.end()

			assertEquals(1, rig.player.index())
			assertEquals("load:b@1", rig.engine.loads().last())
		}

	@Test
	fun a7_theNewOptionsApplyToTheNextBoundary() =
		runTest {
			val rig = gaplessRig()

			rig.plugin?.configure(AutoAdvanceOptions(crossfade = true, crossfadeDuration = 3.0))
			rig.tickToRemaining(9.0)
			rig.tickToRemaining(2.5)

			assertEquals(listOf("secondary:b"), rig.engine.secondaries())
		}

	// A8: a next item with no url must not crash the advance and must say why.
	@Test
	fun a8_aNextTrackWithoutAUrlIsReportedNotSwallowed() =
		runTest {
			val rig = gaplessRig(ids = listOf("a", "b"))
			rig.player.queue(listOf(TestItem("a"), TestItem("b", url = "")))
			rig.player.playItem("a")
			rig.settle()
			val reasons: MutableList<String> = mutableListOf()
			rig.player.on(CoreEvents.ItemFailed) { reasons += it.item.id }
			rig.player.on(CoreEvents.Error) { reasons += it.code }

			rig.end()

			assertTrue(reasons.isNotEmpty(), "a blank url produced no failure the user interface could show")
		}

	// C1: last track, repeat off: the queue is exhausted once and nothing else loads.
	@Test
	fun c1_theLastTrackEndingExhaustsTheQueueOnce() =
		runTest {
			val rig = gaplessRig(ids = listOf("a", "b"), start = "b")
			var exhausted = 0
			rig.player.on(CoreEvents.QueueExhausted) { exhausted += 1 }

			rig.end()

			assertEquals(1, exhausted)
			assertEquals(listOf("load:b@1"), rig.engine.loads())
			assertEquals(1, rig.player.index())
		}

	// C2: last track, repeat all: the wrap is a crossfade into the first track, not a hard cut.
	@Test
	fun c2_repeatAllWrapsWithTheFadeWhenCrossfadeIsOn() =
		runTest {
			val rig =
				gaplessRig(
					ids = listOf("a", "b"),
					start = "b",
					opts = AutoAdvanceOptions(crossfade = true, crossfadeDuration = 3.0),
				)
			rig.player.repeatState(RepeatState.ALL)

			rig.tickToRemaining(9.0)
			rig.tickToRemaining(2.5)

			assertEquals(listOf("secondary:a"), rig.engine.secondaries(), "the wrap had no second-slot warm-up")
			assertEquals(0, rig.player.index())
		}

	@Test
	fun c2_repeatAllWrapWithoutCrossfadeIsTheHardCutToTheFirstTrack() =
		runTest {
			val rig = gaplessRig(ids = listOf("a", "b"), start = "b")
			rig.player.repeatState(RepeatState.ALL)

			rig.end()

			assertEquals(0, rig.player.index())
			assertEquals("load:a@0", rig.engine.loads().last())
		}

	// C3: one track, repeat all: it wraps to itself.
	@Test
	fun c3_aSingleTrackOnRepeatAllRestartsItself() =
		runTest {
			val rig = gaplessRig(ids = listOf("a"))
			rig.player.repeatState(RepeatState.ALL)

			rig.end()

			assertEquals(listOf("load:a@0", "load:a@0"), rig.engine.loads())
		}

	@Test
	fun c3_aSingleTrackOnRepeatAllFadesIntoItselfWithCrossfade() =
		runTest {
			val rig =
				gaplessRig(
					ids = listOf("a"),
					opts = AutoAdvanceOptions(crossfade = true, crossfadeDuration = 3.0),
				)
			rig.player.repeatState(RepeatState.ALL)

			rig.tickToRemaining(9.0)
			rig.tickToRemaining(2.5)

			assertEquals(listOf("secondary:a"), rig.engine.secondaries())
			assertEquals(1, rig.engine.fades().size)
		}

	// C4: repeat one, the track ends on its own: it repeats, it does not move on.
	@Test
	fun c4_repeatOneRepeatsTheTrackThatEnded() =
		runTest {
			val rig = gaplessRig()
			rig.player.repeatState(RepeatState.ONE)

			rig.end()

			assertEquals(0, rig.player.index(), "repeat one moved on to the next track")
			assertEquals(listOf("load:a@0", "load:a@0"), rig.engine.loads())
		}

	// C5: repeat one with crossfade on: no fade into the next track.
	@Test
	fun c5_repeatOneNeverFadesIntoTheNextTrack() =
		runTest {
			val rig = gaplessRig(opts = AutoAdvanceOptions(crossfade = true, crossfadeDuration = 3.0))
			rig.player.repeatState(RepeatState.ONE)

			rig.tickToRemaining(9.0)
			rig.tickToRemaining(2.5)

			assertEquals(emptyList(), rig.engine.fades())
			assertEquals(emptyList(), rig.engine.secondaries())
		}

	// C6: repeat one, the user presses next: it skips past.
	@Test
	fun c6_aUserNextSkipsPastRepeatOne() =
		runTest {
			val rig = gaplessRig()
			rig.player.repeatState(RepeatState.ONE)

			rig.player.next(ActionOptions(source = ActionSource.USER))
			rig.settle()

			assertEquals(1, rig.player.index())
		}

	// C7: an order set before the window is the order the fade follows.
	@Test
	fun c7_theFadeFollowsTheOrderSetBeforeTheWindow() =
		runTest {
			val rig =
				gaplessRig(
					ids = listOf("a", "b", "c", "d"),
					opts = AutoAdvanceOptions(crossfade = true, crossfadeDuration = 3.0),
				)
			rig.player.queueMove(3, 1)
			rig.settle()
			val chosen: String? = rig.player.peekNext()?.id
			assertNotNull(chosen)
			assertEquals("d", chosen)

			rig.tickToRemaining(9.0)
			rig.tickToRemaining(2.5)

			assertEquals(listOf("secondary:d"), rig.engine.secondaries())
		}

	// C7: shuffle on before the window: the fade follows the shuffled order.
	@Test
	fun c7_theFadeFollowsTheShuffledOrder() =
		runTest {
			val rig =
				gaplessRig(
					ids = ('a'..'z').map { it.toString() },
					start = "m",
					opts = AutoAdvanceOptions(crossfade = true, crossfadeDuration = 3.0),
				)
			rig.shuffleToAnotherPlaceWithANextTrack()
			val chosen: String? = rig.player.peekNext()?.id

			rig.tickToRemaining(9.0)
			rig.tickToRemaining(2.5)

			assertEquals(listOf("secondary:$chosen"), rig.engine.secondaries())
			assertEquals(chosen, rig.player.item()?.id)
		}

	// C8: shuffle moves the playing track to a new place and announces it again; the fade still comes.
	@Test
	fun c8_shuffleTurnedOnInsideTheWindowStillFadesIntoTheNewNext() =
		runTest {
			val rig =
				gaplessRig(
					ids = ('a'..'z').map { it.toString() },
					start = "m",
					opts = AutoAdvanceOptions(crossfade = true, crossfadeDuration = 3.0),
				)
			rig.tickToRemaining(9.0)

			rig.shuffleToAnotherPlaceWithANextTrack()
			val now: String? = rig.player.peekNext()?.id
			rig.tickToRemaining(2.5)

			assertEquals(listOf("secondary:$now"), rig.engine.secondaries())
			assertEquals(now, rig.player.item()?.id, "audio and cursor disagree")
		}

	// C8: the next track is moved away inside the window, after the plugin looked at it.
	@Test
	fun c8_aMoveInsideTheWindowChangesWhereTheFadeGoes() =
		runTest {
			val rig =
				gaplessRig(
					ids = listOf("a", "b", "c", "d", "e", "f"),
					opts = AutoAdvanceOptions(crossfade = true, crossfadeDuration = 3.0),
				)
			rig.tickToRemaining(9.0)
			val before: String? = rig.player.peekNext()?.id

			rig.player.queueMove(1, 4)
			rig.settle()
			val now: String? = rig.player.peekNext()?.id
			assertTrue(before != now, "precondition: the move changed what is next")
			rig.tickToRemaining(2.5)

			assertEquals(listOf("secondary:$now"), rig.engine.secondaries(), "the fade went to a stale next track")
			assertEquals(now, rig.player.item()?.id, "audio and cursor disagree")
		}

	// C9: the next track is removed inside the window.
	@Test
	fun c9_aNextTrackRemovedInsideTheWindowIsNotFadedInto() =
		runTest {
			val rig = gaplessRig(opts = AutoAdvanceOptions(crossfade = true, crossfadeDuration = 3.0))
			rig.tickToRemaining(9.0)

			rig.player.queueRemove("b")
			rig.settle()
			rig.tickToRemaining(2.5)

			assertEquals(listOf("secondary:c"), rig.engine.secondaries())
			assertEquals("c", rig.player.item()?.id)
		}

	// C11: a plugin enqueues a track at the head of the queue while the track is ending.
	@Test
	fun c11_aTrackInsertedNextInsideTheWindowIsTheOneFadedInto() =
		runTest {
			val rig = gaplessRig(opts = AutoAdvanceOptions(crossfade = true, crossfadeDuration = 3.0))
			rig.tickToRemaining(9.0)

			rig.player.queueInsert(listOf(TestItem("x")), 1)
			rig.settle()
			rig.tickToRemaining(2.5)

			assertEquals(listOf("secondary:x"), rig.engine.secondaries())
		}

	// C12: an empty cursor and a play call load the first track.
	@Test
	fun c12_playOnAQueueWithoutACursorLoadsTheFirstTrack() =
		runTest {
			val rig = gaplessRig(ids = listOf("p", "q"), opts = null, autoStart = false)

			rig.player.play()
			rig.settle()

			assertEquals(1, rig.engine.loads().size)
			assertEquals("p", rig.player.item()?.id)
		}

	// C13: a generator that answers "stop" stops; it does not fall back to next().
	@Test
	fun c13_aGeneratorThatEndsTheQueueDoesNotFallBackToTheNextTrack() =
		runTest {
			val ends =
				object : PlaylistGenerator {
					override val id: String = "ends"

					override fun next(
						size: Int,
						currentIndex: Int,
					): Int? = null

					override fun previous(
						size: Int,
						currentIndex: Int,
					): Int? = null
				}
			val rig = gaplessRig(opts = AutoAdvanceOptions(generator = ends))

			rig.end()

			assertEquals(0, rig.player.index())
			assertEquals(1, rig.engine.loads().size)
		}
}
