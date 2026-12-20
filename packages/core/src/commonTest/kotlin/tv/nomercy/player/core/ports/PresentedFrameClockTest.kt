// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PresentedFrameClockTest {
	private val ms = 1_000_000L

	@Test
	fun seekingToThePresentedTimeKeepsBothSidesOfEachSubtitleBoundary() {
		val clock = PresentedFrameClock()
		for (boundary in 10L..600_000L step 10) {
			val micros = boundary * 1_000
			clock.onFrame(micros, releaseNs = boundary * ms)
			assertEquals(boundary, playbackMillis(checkNotNull(clock.timeAt(boundary * ms))))
			assertEquals(boundary - 1, playbackMillis((micros - 1) / 1_000_000.0))
		}
	}

	@Test
	fun noFrameYetIsNoAnswer() {
		assertNull(PresentedFrameClock().timeAt(nowNs = 5 * ms))
	}

	@Test
	fun theFrameBeingShownAnswersWithItsOwnPresentationTime() {
		val clock = PresentedFrameClock()
		clock.onFrame(ptsUs = 10_000_000L, releaseNs = 100 * ms)

		assertEquals(10.0, clock.timeAt(nowNs = 100 * ms))
	}

	@Test
	fun betweenTwoFramesTheShownFrameKeepsItsOwnPresentationTime() {
		val clock = PresentedFrameClock()
		clock.onFrame(ptsUs = 10_000_000L, releaseNs = 100 * ms)

		assertEquals(10.0, clock.timeAt(nowNs = 133 * ms))
	}

	@Test
	fun aFrameAnnouncedAheadOfItsReleaseIsNotShownYet() {
		val clock = PresentedFrameClock()
		clock.onFrame(ptsUs = 10_000_000L, releaseNs = 100 * ms)
		clock.onFrame(ptsUs = 10_041_667L, releaseNs = 141 * ms)

		assertEquals(10.0, clock.timeAt(nowNs = 120 * ms))
		assertEquals(10.041667, clock.timeAt(nowNs = 142 * ms))
	}

	@Test
	fun severalFramesAnnouncedAheadStillAnswerWithTheOneOnScreen() {
		val clock = PresentedFrameClock()
		clock.onFrame(ptsUs = 10_000_000L, releaseNs = 100 * ms)
		clock.onFrame(ptsUs = 10_041_667L, releaseNs = 141 * ms)
		clock.onFrame(ptsUs = 10_083_333L, releaseNs = 183 * ms)

		assertEquals(10.041667, clock.timeAt(nowNs = 150 * ms))
	}

	@Test
	fun aPausedVideoHoldsTheLastShownFrame() {
		val clock = PresentedFrameClock()
		clock.onFrame(ptsUs = 10_000_000L, releaseNs = 100 * ms)

		assertEquals(10.0, clock.timeAt(nowNs = 5_000 * ms))
	}

	@Test
	fun aSeekDropsTheFramesUntilTheNextOneArrives() {
		val clock = PresentedFrameClock()
		clock.onFrame(ptsUs = 10_000_000L, releaseNs = 100 * ms)
		clock.reset()

		assertNull(clock.timeAt(nowNs = 110 * ms))
		clock.onFrame(ptsUs = 60_000_000L, releaseNs = 120 * ms)
		assertEquals(60.0, clock.timeAt(nowNs = 121 * ms))
	}

	@Test
	fun theFirstNokiaPictureIsNotVisibleDuringItsPreparationWindow() {
		val clock = PresentedFrameClock()
		val announced = 82_180_987_426_310L
		val release = 82_181_034_807_507L
		clock.onFrame(ptsUs = 116_074_000L, releaseNs = release)

		assertNull(clock.timeAt(announced))
		assertNull(clock.timeAt(release - 1))
		assertEquals(116.074, clock.timeAt(release))
	}

	@Test
	fun noRetainedPictureHasBeenReleasedAfterAReset() {
		val clock = PresentedFrameClock()
		clock.onFrame(ptsUs = 7_590_000L, releaseNs = 100 * ms)
		clock.reset()
		clock.onFrame(ptsUs = 2_002_000L, releaseNs = 200 * ms)
		clock.onFrame(ptsUs = 2_043_708L, releaseNs = 242 * ms)

		assertNull(clock.timeAt(199 * ms))
		assertEquals(2.002, clock.timeAt(200 * ms))
		assertEquals(2.002, clock.timeAt(242 * ms - 1))
		assertEquals(2.043708, clock.timeAt(242 * ms))
	}
}
