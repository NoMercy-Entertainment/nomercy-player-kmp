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
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class FrameRateEstimatorTest {
	@Test
	fun theMedianIntervalGivesTheRate() {
		val estimator = FrameRateEstimator()
		repeat(12) { estimator.onFrame(it * 41_708L) }
		assertEquals(23.976f, assertNotNull(estimator.rate()), 0.01f)
	}

	@Test
	fun oneDroppedFrameDoesNotMoveTheMedian() {
		val estimator = FrameRateEstimator()
		(0 until 12).map { it * 41_708L }.filter { it != 41_708L * 5 }.forEach(estimator::onFrame)
		assertEquals(23.976f, assertNotNull(estimator.rate()), 0.01f)
	}

	@Test
	fun tooFewFramesGiveNoRate() {
		val estimator = FrameRateEstimator()
		repeat(3) { estimator.onFrame(it * 40_000L) }
		assertNull(estimator.rate())
	}
}
