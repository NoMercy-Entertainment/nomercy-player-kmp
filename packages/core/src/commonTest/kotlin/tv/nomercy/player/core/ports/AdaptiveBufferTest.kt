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

class AdaptiveBufferTest {
	private val sample = BufferSample(seconds = 18.0, duration = 3.2, wait = 0.1, bandwidth = 3_280_000.0)
	private val low = BufferLevel(360, 580_000)
	private val middle = BufferLevel(540, 1_200_000)
	private val high = BufferLevel(720, 2_390_000)

	@Test
	fun theShareGrowsOnlyBetweenThreeAndNineSeconds() {
		assertEquals(0.7, bandwidthShareToMoveUp(2.99))
		assertEquals(0.70026667, bandwidthShareToMoveUp(3.01), 0.0000005)
		assertEquals(0.85973333, bandwidthShareToMoveUp(8.99), 0.0000005)
		assertEquals(0.86, bandwidthShareToMoveUp(9.01))
	}

	@Test
	fun oneMorePieceMustFitBothMeasurements() {
		fun holds(
			seconds: Double,
			latest: Double?,
		): Boolean {
			val line = sample.copy(seconds = seconds, bandwidth = 2_100_000.0, latest = latest)
			return bandwidthShareToStay(line, high.bitrate) * line.bandwidth >= high.bitrate
		}

		assertEquals(true, holds(8.0, 1_670_000.0))
		assertEquals(false, holds(7.6, 1_670_000.0))
		assertEquals(false, holds(8.0, 820_000.0))
		assertEquals(false, holds(8.0, null))
		assertEquals(false, holds(8.0, 0.0))
	}

	@Test
	fun twoPiecesOrEnoughTimeToLoadAndKeepTheBetterQuality() {
		assertEquals(6.4, bufferToKeep(sample, middle, high))
		assertEquals(8.332, requireNotNull(bufferToKeep(sample.copy(wait = 3.0), middle, high)), 0.005)
		assertEquals(9.0, bufferToKeep(sample.copy(bandwidth = 2_790_000.0), middle, high))
		assertEquals(6.4, bufferToKeep(sample.copy(seconds = 6.41), middle, high))
	}

	@Test
	fun anUnsafeReplacementLeavesTheBufferAlone() {
		listOf(
			sample.copy(bandwidth = 0.0),
			sample.copy(bandwidth = Double.NaN),
			sample.copy(seconds = 6.4),
			sample.copy(seconds = 6.39),
			sample.copy(bandwidth = 2_770_000.0),
			sample.copy(duration = 0.0),
		).forEach { line -> assertNull(bufferToKeep(line, middle, high)) }

		assertNull(bufferToKeep(sample, low, null))
		assertNull(bufferToKeep(sample, middle, high.copy(bitrate = middle.bitrate)))
		assertNull(bufferToKeep(sample, middle, high.copy(height = 540)))
		assertNull(bufferToKeep(sample, middle, high.copy(height = 544)))
		assertNull(bufferToKeep(sample, middle, high, metered = true))
		assertNull(bufferToKeep(sample, middle, high, replaced = true))
		assertNull(bufferToKeep(sample, high, middle))
	}

	@Test
	fun onlyACompletedDropAndTheFullCooldownReopenThatHeight() {
		val replacements = BufferReplacements()
		replacements.request(high.height, 0)
		replacements.observe(low.height)
		assertEquals(false, replacements.blocked(middle.height, 1))
		assertEquals(true, replacements.blocked(high.height, 23_998))
		replacements.observe(high.height)
		replacements.observe(middle.height)
		assertEquals(true, replacements.blocked(high.height, 23_999))
		assertEquals(false, replacements.blocked(high.height, 24_000))
	}

	@Test
	fun crossingTheUpgradeThresholdAgainKeepsTheHigherPicture() {
		var height: Int = middle.height
		val shown: List<Int> =
			listOf(2_770_000, 2_790_000, 2_770_000, 2_790_000).map { bandwidth ->
				val share: Double =
					if (height == high.height) bandwidthShareToStay(sample, high.bitrate) else bandwidthShareToMoveUp(sample.seconds)
				height = if (bandwidth * share >= high.bitrate) high.height else middle.height
				height
			}
		assertEquals(listOf(540, 720, 720, 720), shown)
	}
}
