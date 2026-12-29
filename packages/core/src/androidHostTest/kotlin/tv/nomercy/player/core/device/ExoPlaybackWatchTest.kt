// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

private const val ONE_SECOND_MS = 1_000L

@OptIn(UnstableApi::class)
@kotlin.OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ExoPlaybackWatchTest {
	private val engine = PlayingEngine()
	private val found: MutableList<Pair<ReasonCode, Double>> = mutableListOf()
	private var sleptMs: Long = 0

	private fun TestScope.watch() =
		ExoPlaybackWatch(backgroundScope, engine, nowMs = { testScheduler.currentTime + sleptMs }) { reason, atSeconds ->
			found += reason to atSeconds
		}

	private fun TestScope.play(seconds: Int) =
		repeat(seconds) {
			engine.playOneSecond()
			advanceTimeBy(ONE_SECOND_MS)
			runCurrent()
		}

	private fun firstFoundIn(
		seconds: Int,
		change: PlayingEngine.() -> Unit = {},
	): Pair<ReasonCode, Double>? {
		runTest {
			engine.change()
			watch().follow()
			play(seconds)
		}
		assertEquals(seconds, engine.looks)
		return found.firstOrNull()
	}

	@Test
	fun aFilmThatPlaysWellIsLookedAtOneTimePerSecondAndNothingIsFound() {
		assertNull(firstFoundIn(seconds = 60))
	}

	@Test
	fun soundWithoutOneFrameIsABlackPicture() {
		assertEquals(ReasonCode.MEASURED_BLACK_PICTURE to 6.0, firstFoundIn(20) { framesPerSecond = 0 })
	}

	@Test
	fun aPictureWithoutSoundIsSilence() {
		assertEquals(ReasonCode.MEASURED_NO_SOUND to 6.0, firstFoundIn(20) { soundPerSecond = 0 })
	}

	@Test
	fun aFilmThatDropsEveryFifthFrameStutters() {
		assertEquals(ReasonCode.MEASURED_DROPPED_FRAMES to 11.0, firstFoundIn(20) { droppedPerSecond = 6 })
	}

	@Test
	fun aFilmThatStandsStillWithDataStopped() {
		assertEquals(ReasonCode.MEASURED_DECODE_ERROR to 0.0, firstFoundIn(20) { isStandingStill = true })
	}

	@Test
	fun waitingWhileDataLoadsIsNoFault() {
		val seen =
			firstFoundIn(60) {
				isStandingStill = true
				state = Player.STATE_BUFFERING
				isLoading = true
			}
		assertNull(seen)
	}

	@Test
	fun aBlackPictureWithoutAViewIsNoFault() {
		val seen =
			firstFoundIn(60) {
				framesPerSecond = 0
				view = Size(0, 0)
			}
		assertNull(seen)
	}

	@Test
	fun aSecondEngineMayTakeTheDecoder() {
		val seen =
			firstFoundIn(60) {
				framesPerSecond = 0
				isAlone = false
			}
		assertNull(seen)
	}

	@Test
	fun aFastFilmMayDropFrames() {
		val seen =
			firstFoundIn(60) {
				droppedPerSecond = 24
				speed = 1.5f
			}
		assertNull(seen)
	}

	@Test
	fun aFrameEffectHidesTheFramesAndNotTheSound() {
		val seen =
			firstFoundIn(20) {
				countsFrames = false
				framesPerSecond = 0
				soundPerSecond = 0
			}
		assertEquals(ReasonCode.MEASURED_NO_SOUND, seen?.first)
	}

	@Test
	fun nobodyLooksWhileItIsPausedOrAfterItStopped() =
		runTest {
			val watch = watch()
			watch.follow()
			play(seconds = 3)
			engine.isPlaying = false
			watch.follow()
			play(seconds = 10)
			assertEquals(3, engine.looks)

			engine.isPlaying = true
			watch.follow()
			play(seconds = 2)
			watch.stop()
			play(seconds = 10)
			assertEquals(5, engine.looks)
		}

	@Test
	fun anotherVariantIsMeasuredFromItsStart() =
		runTest {
			engine.framesPerSecond = 0
			val watch = watch()
			watch.follow()
			repeat(5) {
				play(seconds = 4)
				watch.restart()
			}
			assertEquals(emptyList(), found)
			assertEquals(20, engine.looks)
		}

	private fun troublesIn(
		seconds: Int,
		change: PlayingEngine.() -> Unit,
	): List<PictureTrouble> {
		val troubles: MutableList<PictureTrouble> = mutableListOf()
		runTest {
			engine.change()
			ExoPlaybackWatch(
				backgroundScope,
				engine,
				nowMs = { testScheduler.currentTime },
				trouble = { seen, _ -> troubles += seen },
			) { _, _ -> }.follow()
			play(seconds)
		}
		return troubles
	}

	@Test
	fun aThirdOfTheDeclaredFramesIsToldAsMissing() {
		assertEquals(PictureTrouble.FRAMES_MISSING, troublesIn(5) { framesPerSecond = 8 }.first())
	}

	@Test
	fun noFrameAtAllAsksForTheFileToBeLookedAt() {
		assertEquals(listOf(PictureTrouble.NOTHING_SHOWN), troublesIn(10) { framesPerSecond = 0 })
	}

	@Test
	fun theTimeTheDeviceSleptIsNoTimeStandingStill() =
		runTest {
			engine.isStandingStill = true
			watch().follow()
			play(seconds = 5)
			sleptMs = 60 * ONE_SECOND_MS
			play(seconds = 5)
			assertEquals(emptyList(), found)
			assertEquals(10, engine.looks)
		}
}
