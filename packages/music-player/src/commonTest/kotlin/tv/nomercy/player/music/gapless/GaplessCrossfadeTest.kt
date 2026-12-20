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
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.player.RepeatState
import tv.nomercy.player.music.MusicEvents
import tv.nomercy.player.music.queue.AutoAdvanceOptions
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Plain gapless, crossfade on, no skip involved: scenario groups B, D, G, H, I and J
 * of C:/Projects/.work/build/plain-gapless/kmp-music/scenarios.md.
 * The real NMMusicPlayer and AutoAdvancePlugin, a scripted two-slot engine.
 */
class GaplessCrossfadeTest {
	private val fade = AutoAdvanceOptions(crossfade = true, crossfadeDuration = 3.0)

	// B1: the ending-soon window opens at 10 s; a 3 s fade belongs in the last 3 s.
	@Test
	fun b1_theFadeStartsWhenTheFadeLengthIsLeftNotWhenTheWindowOpens() =
		runTest {
			val rig = gaplessRig(opts = fade)

			rig.tickToRemaining(9.0)
			assertEquals(emptyList(), rig.engine.fades(), "the fade started 6 s too early, at the window opening")

			rig.tickToRemaining(2.9)
			assertEquals(listOf("fade:3000"), rig.engine.fades())
		}

	// B2: after the fade the cursor is on the track that is playing.
	@Test
	fun b2_theCursorMovesToTheTrackTheFadeEndedOn() =
		runTest {
			val rig = gaplessRig(opts = fade)

			rig.tickToRemaining(9.0)
			rig.tickToRemaining(2.5)

			assertEquals(1, rig.player.index(), "audio plays b, the cursor still says a")
			assertEquals("b", rig.player.item()?.id)
		}

	@Test
	fun b2_theEndOfTheFadedTrackAdvancesToTheOneAfterNotToItself() =
		runTest {
			val rig = gaplessRig(opts = fade)
			rig.tickToRemaining(9.0)
			rig.tickToRemaining(2.5)

			rig.end()

			assertEquals(2, rig.player.index(), "the end of b played b again")
			assertEquals("load:c@2", rig.engine.loads().last())
		}

	// B7: a second crossfade while one runs is refused.
	@Test
	fun b7_aSecondCrossfadeWhileOneRunsIsRefused() =
		runTest {
			val rig = gaplessRig(opts = null)
			rig.engine.fadeGate = CompletableDeferred()
			val items = rig.player.queue()
			var first: Boolean? = null
			backgroundScope.launch { first = rig.player.crossfadeTo(items[1], 3.0) }
			rig.settle()

			val second: Boolean = rig.player.crossfadeTo(items[2], 3.0)

			assertFalse(second)
			assertEquals(1, rig.engine.fades().size)
			rig.engine.fadeGate?.complete(Unit)
			rig.settle()
			assertEquals(true, first)
		}

	// B9 / B10: a fade that cannot run must fall back to the hard cut, not die inside the plugin.
	@Test
	fun b10_anEngineThatCannotFadeFallsBackToTheHardCut() =
		runTest {
			val rig = gaplessRig(opts = fade)
			rig.engine.crossfadeSupported = false

			rig.tickToRemaining(9.0)
			rig.tickToRemaining(2.5)
			rig.end()

			assertEquals(1, rig.player.index())
			assertEquals("load:b@1", rig.engine.loads().last())
		}

	// B11: a zero duration is a refusal, and the end is a hard cut.
	@Test
	fun b11_aZeroLengthFadeIsAHardCut() =
		runTest {
			val rig = gaplessRig(opts = AutoAdvanceOptions(crossfade = true, crossfadeDuration = 0.0))

			rig.tickToRemaining(9.0)
			rig.tickToRemaining(0.5)
			rig.end()

			assertEquals(emptyList(), rig.engine.fades())
			assertEquals("load:b@1", rig.engine.loads().last())
		}

	// B13 / G2: the second track fails to load: a hard cut follows and no fade was announced.
	@Test
	fun b13_aSecondSlotThatFailsToLoadIsAHardCutWithNoFadeAnnounced() =
		runTest {
			val rig = gaplessRig(opts = fade)
			rig.engine.secondaryFailure = IllegalStateException("secondary load failed")
			val starts: MutableList<String> = mutableListOf()
			rig.player.on(MusicEvents.CrossfadeStart) { starts += it.to.id }

			rig.tickToRemaining(9.0)
			rig.tickToRemaining(2.5)
			rig.engine.secondaryFailure = null
			rig.end()

			assertEquals(emptyList(), starts, "the hub was told about a fade that never began")
			assertEquals(1, rig.player.index())
			assertEquals(1, rig.engine.loads().count { it == "load:b@1" }, "b loaded twice")
			assertFalse(rig.player.isTransitioning())
		}

	// B14: the old track ends while the fade is still running.
	@Test
	fun b14_anEndedDuringAFadeDoesNotLoadOverTheFade() =
		runTest {
			val rig = gaplessRig(opts = fade)
			rig.engine.fadeGate = CompletableDeferred()
			rig.tickToRemaining(9.0)
			rig.tickToRemaining(2.5)
			assertTrue(rig.player.isTransitioning(), "precondition: the fade is running")

			rig.end()

			assertEquals(listOf("load:a@0"), rig.engine.loads(), "the track loaded on the primary under a running fade")
		}

	// B16: canceling a fade drops the second slot and announces no completion.
	@Test
	fun b16_aCanceledFadeCompletesNothing() =
		runTest {
			val rig = gaplessRig(opts = fade)
			rig.engine.fadeGate = CompletableDeferred()
			val completed: MutableList<String> = mutableListOf()
			rig.player.on(MusicEvents.CrossfadeComplete) { completed += it.item.id }
			rig.tickToRemaining(9.0)
			rig.tickToRemaining(2.5)

			rig.player.cancelCrossfade()
			rig.engine.fadeGate?.complete(Unit)
			rig.settle()

			assertEquals(emptyList(), completed)
			assertTrue(rig.engine.log.contains("dispose"))
			assertEquals(0, rig.player.index(), "a canceled fade must not move the cursor")
		}

	// B17: a track shorter than the window: the fade still waits for the last seconds.
	@Test
	fun b17_aShortTrackFadesInItsLastSecondsNotAtItsStart() =
		runTest {
			val rig = gaplessRig(opts = fade)

			rig.engine.tick(0.0, 8.0)
			rig.settle()
			assertEquals(emptyList(), rig.engine.fades(), "an 8 s track faded out as soon as it began")

			rig.engine.tick(5.5, 8.0)
			rig.settle()
			assertEquals(1, rig.engine.fades().size)
		}

	// B18: unknown duration: no window, hard cut.
	@Test
	fun b18_anUnknownDurationNeverFadesAndTheEndIsAHardCut() =
		runTest {
			val rig = gaplessRig(opts = fade)

			rig.engine.tick(30.0, 0.0)
			rig.settle()
			rig.end()

			assertEquals(emptyList(), rig.engine.fades())
			assertEquals("load:b@1", rig.engine.loads().last())
		}

	// D1: a pause inside the window does not spend the fade.
	@Test
	fun d1_aPauseInsideTheWindowStillFadesWhenPlayResumes() =
		runTest {
			val rig = gaplessRig(opts = fade)
			rig.tickToRemaining(9.0)

			rig.player.pause()
			rig.settle()
			assertEquals(emptyList(), rig.engine.fades())
			rig.player.play()
			rig.tickToRemaining(2.5)

			assertEquals(1, rig.engine.fades().size)
		}

	// D3: seeking back out of the window re-arms the boundary.
	@Test
	fun d3_seekingBackOutOfTheWindowAndInAgainWarnsAgain() =
		runTest {
			val rig = gaplessRig(opts = null)
			var warned = 0
			rig.player.on(CoreEvents.ItemEndingSoon) { warned += 1 }

			rig.tickToRemaining(9.0)
			rig.tickToRemaining(100.0)
			rig.tickToRemaining(9.0)

			assertEquals(2, warned, "the second approach to the end got no warning")
		}

	// D4: a seek straight into the last seconds starts the fade at once.
	@Test
	fun d4_aSeekIntoTheLastSecondsFades() =
		runTest {
			val rig = gaplessRig(opts = fade)

			rig.tickToRemaining(2.0)

			assertEquals(1, rig.engine.fades().size)
		}

	// D6: next pressed during a fade drops the fade first.
	@Test
	fun d6_nextDuringAFadeReleasesTheSecondSlotBeforeLoading() =
		runTest {
			val rig = gaplessRig(opts = fade)
			rig.engine.fadeGate = CompletableDeferred()
			rig.tickToRemaining(9.0)
			rig.tickToRemaining(2.5)

			rig.player.next()
			rig.settle()

			val disposeAt: Int = rig.engine.log.indexOf("dispose")
			val loadAt: Int = rig.engine.log.indexOfLast { it.startsWith("load:") }
			assertTrue(disposeAt in 0 until loadAt, "the load ran under a live fade: ${rig.engine.log}")
		}

	// D7: previous right after a fade goes to the track before the one playing.
	@Test
	fun d7_previousAfterAFadeGoesBackOneTrackNotTwo() =
		runTest {
			val rig = gaplessRig(opts = fade)
			rig.tickToRemaining(9.0)
			rig.tickToRemaining(2.5)

			rig.player.previous()
			rig.settle()

			assertEquals("a", rig.player.item()?.id)
		}

	// E3 stays an app-level matter; E7 / K2: teardown while a fade runs.
	@Test
	fun k2_disposingThePlayerDuringAFadeReleasesTheSecondSlot() =
		runTest {
			val rig = gaplessRig(opts = fade)
			rig.engine.fadeGate = CompletableDeferred()
			rig.tickToRemaining(9.0)
			rig.tickToRemaining(2.5)

			rig.player.dispose()

			assertTrue(rig.engine.log.contains("dispose"), "the second slot outlived the player")
		}

	// G1: the host hooks on the plugin run.
	@Test
	fun g1_theHostHooksRunAtTheirMoments() =
		runTest {
			val rig = gaplessRig(opts = fade)
			val seen: MutableList<String> = mutableListOf()
			rig.plugin?.addPreloadHandler { seen += "preload:${it?.id}" }
			rig.plugin?.addCrossfadeHandler { next, seconds -> seen += "crossfade:${next?.id}:$seconds" }
			rig.plugin?.addEndedHandler { seen += "ended" }

			rig.tickToRemaining(9.0)
			rig.tickToRemaining(2.5)
			rig.end()

			assertEquals(listOf("preload:b", "crossfade:b:3.0", "ended"), seen)
		}

	// H1: every boundary fades, not every other one.
	@Test
	fun h1_theSecondBoundaryFadesToo() =
		runTest {
			val rig = gaplessRig(opts = fade)
			rig.tickToRemaining(9.0)
			rig.tickToRemaining(2.5)

			rig.tickToRemaining(9.0)
			rig.tickToRemaining(2.5)

			assertEquals(listOf("secondary:b", "secondary:c"), rig.engine.secondaries())
			assertEquals(2, rig.player.index())
		}

	// I1: the engine reports the end twice; one track is not skipped unheard.
	@Test
	fun i1_aDoubleEndedMovesOneTrackNotTwo() =
		runTest {
			val rig = gaplessRig()

			rig.engine.end()
			rig.engine.end()
			rig.settle()

			assertEquals(1, rig.player.index())
			assertEquals(listOf("load:a@0", "load:b@1"), rig.engine.loads())
		}

	// I2: the first tick inside the window is already past the estimated duration.
	@Test
	fun i2_aTickPastTheEstimatedDurationStillWarns() =
		runTest {
			val rig = gaplessRig(opts = null)
			var warned = 0
			rig.player.on(CoreEvents.ItemEndingSoon) { warned += 1 }

			rig.tickToRemaining(150.0)
			rig.engine.tick(200.5, 200.0)
			rig.settle()

			assertEquals(1, warned, "the window was missed and the end was a hard cut")
		}

	// I3: the track ends in the same tick the fade starts.
	@Test
	fun i3_anEndedInTheTickTheFadeStartsDoesNotDoubleLoad() =
		runTest {
			val rig = gaplessRig(opts = fade)
			rig.tickToRemaining(9.0)

			rig.engine.tick(197.5, 200.0)
			rig.engine.end()
			rig.settle()

			assertEquals(1, rig.player.index())
			val primaryLoadsOfB: Int = rig.engine.loads().count { it.startsWith("load:b") }
			val secondaryLoadsOfB: Int = rig.engine.secondaries().count { it == "secondary:b" }
			assertEquals(1, primaryLoadsOfB + secondaryLoadsOfB, "b was loaded twice: ${rig.engine.log}")
		}

	// J1: repeat set to ONE after the fade was armed drops the fade.
	@Test
	fun j1_repeatOneSetInsideTheWindowCancelsTheFade() =
		runTest {
			val rig = gaplessRig(opts = fade)
			rig.tickToRemaining(9.0)

			rig.player.repeatState(RepeatState.ONE)
			rig.tickToRemaining(2.5)

			assertEquals(emptyList(), rig.engine.fades(), "the user asked to repeat and heard the next track")
		}

	@Test
	fun j1_repeatOneSetDuringARunningFadeReleasesIt() =
		runTest {
			val rig = gaplessRig(opts = fade)
			rig.engine.fadeGate = CompletableDeferred()
			rig.tickToRemaining(9.0)
			rig.tickToRemaining(2.5)

			rig.player.repeatState(RepeatState.ONE)
			rig.settle()

			assertTrue(rig.engine.log.contains("dispose"))
		}
}
