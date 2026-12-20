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
import tv.nomercy.player.core.player.ActionOptions
import tv.nomercy.player.core.player.ActionSource
import tv.nomercy.player.core.player.RepeatState
import tv.nomercy.player.music.MusicEvents
import tv.nomercy.player.music.queue.AutoAdvanceOptions
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What the listener hears after a fade is dropped while the real fader runs, one second in. */
class GaplessFadeDropTest {
	private val fade = AutoAdvanceOptions(crossfade = true, crossfadeDuration = 3.0)

	private suspend fun TestScope.fadingRig(
		start: String = "a",
		ids: List<String> = listOf("a", "b", "c", "d"),
	): GaplessRig<SlotEngine> {
		val rig = gaplessRig(SlotEngine(), ids = ids, opts = fade, start = start)
		rig.tickToRemaining(2.5)
		rig.pass(ONE_SECOND)
		assertTrue(rig.player.isTransitioning(), "precondition: the fade is running")
		assertEquals(2, rig.engine.audible().size, "precondition: both tracks are audible")
		return rig
	}

	/** The old fade is over for good: one live engine, at full volume, on [track]. */
	private fun GaplessRig<SlotEngine>.assertOnlyHears(track: String) {
		pass(TEN_SECONDS)
		assertFalse(engine.current.released, "playback ended on a released engine")
		assertEquals(listOf(track), engine.audible())
		assertEquals(1f, engine.current.gain, "the dropped fade left the volume ramped down")
		assertNull(engine.standby, "the dropped fade swapped the engines")
		assertFalse(player.isTransitioning())
	}

	@Test
	fun anUndisturbedFadeLandsOnTheNextTrack() =
		runTest {
			val rig = fadingRig()

			rig.pass(TEN_SECONDS)

			assertEquals(listOf("b"), rig.engine.audible())
			assertEquals(1f, rig.engine.current.gain)
			assertEquals("b", rig.player.item()?.id)
		}

	@Test
	fun nextDuringAFadePlaysTheNextTrack() =
		runTest {
			val rig = fadingRig()

			rig.player.next()

			rig.assertOnlyHears("b")
			assertEquals(1, rig.player.index())
		}

	@Test
	fun previousDuringAFadePlaysThePreviousTrack() =
		runTest {
			val rig = fadingRig(start = "b")

			rig.player.previous()

			rig.assertOnlyHears("a")
			assertEquals(0, rig.player.index())
		}

	@Test
	fun pickingATrackDuringAFadePlaysThatTrack() =
		runTest {
			val rig = fadingRig()

			rig.player.item("d", true)

			rig.assertOnlyHears("d")
		}

	@Test
	fun playItemDuringAFadePlaysThatTrack() =
		runTest {
			val rig = fadingRig()

			rig.player.playItem("d")

			rig.assertOnlyHears("d")
		}

	@Test
	fun repeatOneDuringAFadeKeepsTheTrackAtFullVolume() =
		runTest {
			val rig = fadingRig()

			rig.player.repeatState(RepeatState.ONE)

			rig.assertOnlyHears("a")
			assertEquals(0, rig.player.index())
		}

	@Test
	fun stopDuringAFadeIsSilentForGood() =
		runTest {
			val rig = fadingRig()

			rig.player.stop()
			rig.pass(TEN_SECONDS)

			assertEquals(emptyList(), rig.engine.audible())
			assertFalse(rig.engine.current.released)
		}

	@Test
	fun disposeDuringAFadeReleasesTheSecondEngineAndNeverSwaps() =
		runTest {
			val rig = fadingRig()
			val playing: SlotEngine.Slot = rig.engine.current
			val second: SlotEngine.Slot? = rig.engine.standby

			rig.player.dispose()
			rig.pass(TEN_SECONDS)

			assertEquals(true, second?.released, "the second engine outlived the player")
			assertEquals(playing, rig.engine.current, "the fade swapped engines after the player was gone")
		}

	@Test
	fun aCanceledFadeCompletesNothingAndMovesNothing() =
		runTest {
			val rig = fadingRig()
			val completed: MutableList<String> = mutableListOf()
			rig.player.on(MusicEvents.CrossfadeComplete) { completed += it.item.id }

			rig.player.cancelCrossfade()

			rig.assertOnlyHears("a")
			assertEquals(emptyList(), completed)
			assertEquals(0, rig.player.index())
		}

	// D2: a pause reaches one engine, so the fade may not go on in the other.
	@Test
	fun pauseDuringAFadeIsSilentAndPlayResumesTheTrack() =
		runTest {
			val rig = fadingRig()

			rig.player.pause()
			rig.pass(TEN_SECONDS)
			assertEquals(emptyList(), rig.engine.audible(), "music kept playing after pause")

			rig.player.play()
			rig.assertOnlyHears("a")
		}

	// D2 with a hub: its frame already moved the cursor to b, so b is what play must resume.
	@Test
	fun pauseAfterTheCursorMovedResumesTheTrackTheCursorNames() =
		runTest {
			val rig = fadingRig()
			rig.player.seekToIndex(2)

			rig.player.pause()
			rig.pass(TEN_SECONDS)
			rig.player.play()

			rig.assertOnlyHears("b")
			assertEquals("b", rig.player.item()?.id)
		}

	// D5: the user goes back into the track that is fading out.
	@Test
	fun aUserSeekDuringAFadeStaysOnTheTrackAndFadesAgainAtItsEnd() =
		runTest {
			val rig = fadingRig()

			rig.player.time(60.0)

			rig.assertOnlyHears("a")
			rig.tickToRemaining(100.0)
			rig.tickToRemaining(2.5)
			rig.pass(TEN_SECONDS)
			assertEquals(listOf("b"), rig.engine.audible())
		}

	// D5: a position correction from the hub is no reason to drop the fade.
	@Test
	fun aRemoteSeekDuringAFadeLetsItFinish() =
		runTest {
			val rig = fadingRig()

			rig.player.time(198.0, ActionOptions(source = ActionSource.REMOTE))
			rig.pass(TEN_SECONDS)

			assertEquals(listOf("b"), rig.engine.audible())
		}

	// A held end belongs to the track that ended; the user's next already answered it.
	@Test
	fun nextAfterTheTrackEndedInsideTheFadeMovesOneTrack() =
		runTest {
			val rig = fadingRig()
			rig.end()

			rig.player.next()

			rig.assertOnlyHears("b")
			assertEquals(listOf("load:a@0", "load:b@1"), rig.engine.loads())
		}

	@Test
	fun repeatOneAfterTheTrackEndedInsideTheFadePlaysItAgain() =
		runTest {
			val rig = fadingRig()
			rig.end()

			rig.player.repeatState(RepeatState.ONE)

			rig.assertOnlyHears("a")
			assertEquals(listOf("load:a@0", "load:a@0"), rig.engine.loads())
		}

	@Test
	fun stopAfterTheTrackEndedInsideTheFadeStaysStopped() =
		runTest {
			val rig = fadingRig()
			rig.end()

			rig.player.stop()
			rig.pass(TEN_SECONDS)

			assertEquals(listOf("load:a@0"), rig.engine.loads())
			assertEquals(emptyList(), rig.engine.audible())
		}

	// The canceled call returns after the new one began; it must not report the new one as over.
	@Test
	fun aFadeStartedRightAfterACancelIsItsOwn() =
		runTest {
			val rig = fadingRig()
			val target = rig.player.queue()[2]
			rig.player.cancelCrossfade()

			backgroundScope.launch { rig.player.crossfadeTo(target, 3.0) }
			rig.settle()
			rig.pass(ONE_SECOND)
			assertTrue(rig.player.isTransitioning(), "the canceled fade ended the new one's transition")

			rig.pass(TEN_SECONDS)
			assertEquals(listOf("c"), rig.engine.audible())
			assertEquals(1f, rig.engine.current.gain)
		}

	@Test
	fun aCancelWhileTheSecondTrackLoadsStartsNoFade() =
		runTest {
			val rig = gaplessRig(SlotEngine(), opts = fade)
			rig.engine.secondaryGate = CompletableDeferred()
			var starts = 0
			rig.player.on(MusicEvents.CrossfadeStart) { starts += 1 }
			rig.tickToRemaining(2.5)

			rig.player.next()
			rig.engine.secondaryGate?.complete(Unit)

			rig.assertOnlyHears("b")
			assertEquals(0, starts, "a fade was announced after it was canceled")
		}

	@Test
	fun removingTheNextTrackDuringAFadeStaysOnThePlayingTrack() =
		runTest {
			val rig = fadingRig()

			rig.player.queueRemove("b")

			rig.assertOnlyHears("a")
			assertEquals(0, rig.player.index())
		}

	@Test
	fun pauseAfterTheTrackEndedInsideTheFadeWaitsOnTheNextTrack() =
		runTest {
			val rig = fadingRig()
			rig.end()

			rig.player.pause()
			rig.pass(TEN_SECONDS)
			assertEquals(emptyList(), rig.engine.audible(), "the next track started on a paused player")

			rig.player.play()
			rig.assertOnlyHears("b")
			assertEquals("b", rig.player.item()?.id)
		}

	// A toggle reaches the pause without the player's own pause().
	@Test
	fun togglingToPauseDuringAFadeIsSilent() =
		runTest {
			val rig = fadingRig()

			rig.player.togglePlayback()
			rig.pass(TEN_SECONDS)

			assertEquals(emptyList(), rig.engine.audible())
		}

	private companion object {
		const val ONE_SECOND = 1_000L
		const val TEN_SECONDS = 10_000L
	}
}
