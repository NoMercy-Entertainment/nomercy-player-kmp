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
import tv.nomercy.player.core.player.PlayerPhase
import tv.nomercy.player.core.player.RepeatState
import tv.nomercy.player.music.MusicEvents
import tv.nomercy.player.music.queue.AutoAdvanceOptions
import tv.nomercy.player.music.scrobble.ScrobbleContext
import tv.nomercy.player.music.scrobble.ScrobblePlugin
import tv.nomercy.player.music.scrobble.Scrobbler
import tv.nomercy.player.testing.TestItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Plain gapless, crossfade on, no skip involved: scenario groups B, D, G, H, I and J.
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

	@Test
	fun b3_anEndInsideTheFadeDoesNotLeaveThePlayerEndedWhileTheNextTrackPlays() =
		runTest {
			val rig = gaplessRig(opts = fade)
			rig.engine.fadeGate = CompletableDeferred()
			rig.tickToRemaining(9.0)
			rig.tickToRemaining(2.5)
			val announced = mutableListOf<String>()
			rig.player.on(CoreEvents.Ended) { announced += "ended" }
			rig.player.on(CoreEvents.Item) { announced += "item:${it.item?.id}" }
			rig.player.on(CoreEvents.Play) { announced += "play" }

			rig.end()
			rig.engine.fadeGate?.complete(Unit)
			rig.settle()

			assertEquals(listOf("ended", "item:b", "play"), announced, "the system session stays on stopped")
			assertEquals(PlayerPhase.PLAYING, rig.player.phase())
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

	// B3 / B5 / E2: no hub frame ever comes; the new track's positions still flow.
	@Test
	fun b3_thePositionsOfTheFadedTrackFlowWithoutAHub() =
		runTest {
			val rig = gaplessRig(opts = fade)
			rig.tickToRemaining(2.5)
			val heard: MutableList<Double> = mutableListOf()
			rig.player.on(CoreEvents.Time) { heard += it.time }

			rig.engine.tick(4.0, 180.0)
			rig.settle()

			assertEquals(listOf(4.0), heard, "the new track's position was dropped as stale")
			assertEquals(180.0, rig.player.duration())
		}

	// B9: the next track has no url: reported, and no fade begins.
	@Test
	fun b9_aNextTrackWithoutAUrlIsReportedAndNeverFadedInto() =
		runTest {
			val rig = gaplessRig(ids = listOf("a", "b"), opts = fade)
			rig.player.queue(listOf(TestItem("a"), TestItem("b", url = "")))
			rig.player.playItem("a")
			rig.settle()
			val failed: MutableList<String> = mutableListOf()
			rig.player.on(CoreEvents.ItemFailed) { failed += it.item.id }

			rig.tickToRemaining(2.5)
			rig.end()

			assertEquals(emptyList(), rig.engine.fades())
			assertTrue("b" in failed, "nothing told the listener why the music stopped: $failed")
		}

	// B12: a slow second load holds the fade back, and the end waits for it.
	@Test
	fun b12_theFadeWaitsForASlowSecondTrack() =
		runTest {
			val rig = gaplessRig(opts = fade)
			rig.engine.secondaryGate = CompletableDeferred()
			rig.tickToRemaining(2.5)
			assertEquals(emptyList(), rig.engine.fades(), "the fade began with nothing to fade into")
			rig.end()

			rig.engine.secondaryGate?.complete(Unit)
			rig.settle()

			assertEquals(1, rig.engine.fades().size)
			assertEquals(1, rig.player.index())
			assertEquals(listOf("load:a@0"), rig.engine.loads(), "b was loaded a second time")
		}

	// B12 and B13 together: slow, ended, then failed: the held end becomes the hard cut.
	@Test
	fun b12_aSlowSecondTrackThatFailsAfterTheEndIsAHardCut() =
		runTest {
			val rig = gaplessRig(opts = fade)
			rig.engine.secondaryGate = CompletableDeferred()
			rig.engine.secondaryFailure = IllegalStateException("secondary load failed")
			rig.tickToRemaining(2.5)
			rig.end()

			rig.engine.secondaryGate?.complete(Unit)
			rig.settle()

			assertEquals(listOf("load:a@0", "load:b@1"), rig.engine.loads())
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

	// D10: the app swaps the plugin on a settings change; before the window the new one fades.
	@Test
	fun d10_crossfadeTurnedOnBeforeTheWindowFades() =
		runTest {
			val rig = gaplessRig()
			rig.tickToRemaining(100.0)

			rig.register(fade)
			rig.tickToRemaining(9.0)
			rig.tickToRemaining(2.5)

			assertEquals(1, rig.engine.fades().size)
			assertEquals(1, rig.player.index())
		}

	// D11: swapped inside the window, after the one warning: the end is a hard cut, once.
	@Test
	fun d11_crossfadeTurnedOnInsideTheWindowStillMovesOneTrack() =
		runTest {
			val rig = gaplessRig()
			rig.tickToRemaining(9.0)

			rig.register(fade)
			rig.tickToRemaining(2.5)
			rig.end()

			assertEquals(listOf("load:a@0", "load:b@1"), rig.engine.loads())
		}

	// D12: switched off while a fade runs: the fade finishes and the cursor goes with it.
	@Test
	fun d12_crossfadeTurnedOffDuringAFadeStillMovesTheCursor() =
		runTest {
			val rig = gaplessRig(opts = fade)
			rig.engine.fadeGate = CompletableDeferred()
			rig.tickToRemaining(2.5)

			rig.register(AutoAdvanceOptions())
			rig.engine.fadeGate?.complete(Unit)
			rig.settle()
			assertEquals(1, rig.player.index(), "the audio is on b, the cursor still says a")

			rig.end()
			assertEquals("load:c@2", rig.engine.loads().last())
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

	// E3: a track that fades out never reports Ended, and is still scrobbled once.
	@Test
	fun e3_aTrackThatFadesOutIsScrobbledOnce() =
		runTest {
			val scrobbled: MutableList<String> = mutableListOf()
			val service =
				object : Scrobbler {
					override suspend fun nowPlaying(trackId: String) = Unit

					override suspend fun scrobble(
						trackId: String,
						context: ScrobbleContext,
					) {
						scrobbled += trackId
					}
				}
			// Queued after the plugin, which starts counting at the item event.
			val rig = gaplessRig(ids = emptyList(), opts = fade, start = "a", autoStart = false)
			rig.player.addPlugin(ScrobblePlugin(service))
			rig.player.queue(listOf("a", "b", "c").map { TestItem(it) })
			rig.player.playItem("a")
			rig.settle()

			for (remaining in 200 downTo 3) rig.tickToRemaining(remaining.toDouble())

			assertEquals("b", rig.player.item()?.id, "precondition: faded")
			assertEquals(listOf("a"), scrobbled)
		}

	// G3: a listener sends the fade elsewhere; the cursor follows the audio.
	@Test
	fun g3_aRewrittenFadeTargetIsWhereTheCursorGoes() =
		runTest {
			val rig = gaplessRig(opts = fade)
			val other = rig.player.queue()[2]
			rig.player.on(MusicEvents.BeforeCrossfade) { it.data = it.data.copy(to = other) }

			rig.tickToRemaining(2.5)

			assertEquals(listOf("secondary:c"), rig.engine.secondaries())
			assertEquals("c", rig.player.item()?.id)
		}

	// K1: one track twice in a row: the fade lands on the second copy, and the end moves past it.
	@Test
	fun k1_aTrackQueuedTwiceFadesOntoItsSecondCopy() =
		runTest {
			val rig = gaplessRig(ids = listOf("a", "a", "b"), opts = fade)

			rig.tickToRemaining(2.5)
			assertEquals(1, rig.player.index())

			rig.end()
			assertEquals("load:b@2", rig.engine.loads().last())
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

	// I1: a late second end, after the next track loaded, still moves one track only.
	@Test
	fun i1_aSecondEndedWhileTheNextTrackLoadsMovesOneTrack() =
		runTest {
			val rig = gaplessRig()
			rig.engine.loadGate = CompletableDeferred()

			rig.end()
			rig.end()
			rig.engine.loadGate?.complete(Unit)
			rig.settle()

			assertEquals(listOf("load:a@0", "load:b@1"), rig.engine.loads())
		}
}
