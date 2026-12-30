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
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val FAST_BYTES_PER_100_MS = 250_000
private const val SLOW_BYTES_PER_100_MS = 3_125

class LineRateTest {
	private val line = LineRate()
	private val fullHd = LoadingPiece(bitrate = 5_000_000, durationSeconds = 6.0, bufferedAheadSeconds = 18.0)

	private fun load(
		bytesPerStep: Int,
		fromMs: Long,
		untilMs: Long,
	) {
		line.started(fromMs)
		(fromMs + 100..untilMs step 100).forEach { nowMs -> line.received(bytesPerStep, nowMs) }
	}

	// line/parallel-estimate
	@Test
	fun overlappingSoundAndVideoCountAllBytesAndOnlyOneSecondOfElapsedTime() {
		line.started(0)
		line.received(200_000, 400)
		line.started(400)
		line.received(50_000, 600)
		line.ended()
		line.received(350_000, 1_000)
		line.ended()

		assertEquals(4_800_000L, line.bitrate)
		assertFalse(line.isTooSlowFor(fullHd.copy(bitrate = 2_000_000), 1_000))
	}

	@Test
	fun aRetryCannotSpendAnotherCancellationUntilASmallerPieceArrives() {
		val pieces = PieceCancellations()
		assertTrue(pieces.allow(0L, 2_390_000))
		assertTrue(pieces.allow(3_200_000L, 2_390_000))
		assertFalse(pieces.allow(0L, 1_200_000))
		pieces.completed(0L, 2_390_000)
		assertFalse(pieces.allow(0L, 2_390_000))
		pieces.completed(0L, 1_200_000)
		assertTrue(pieces.allow(0L, 1_200_000))
	}

	@Test
	fun aFinishedPieceUsesItsOwnLoadTimeAndTheSlowerOfBothAverages() {
		val rates = PieceRates()
		rates.record(500_000L, 4_000L)
		rates.record(780_000L, 4_000L)
		assertEquals(1_560_000.0, rates.latest)
		assertEquals(1_373_333.33, requireNotNull(rates.bandwidth), 0.01)
		rates.record(500_000L, 4_000L)
		assertTrue(requireNotNull(rates.bandwidth) < 1_160_000.0)
	}

	@Test
	fun aSmallFastFileDoesNotMeasureTheLine() {
		line.started(0)
		line.received(20_000, 300)
		assertNull(line.bitrate)
	}

	@Test
	fun shortPiecesMeasureTheFasterLineWithoutCountingIdleTime() {
		load(SLOW_BYTES_PER_100_MS, 0, 1_500)
		line.ended()
		repeat(3) { index ->
			val start: Long = 2_000L + index * 3_200L
			load(41_000, start, start + 500)
			line.ended()
		}
		assertEquals(3_280_000L, line.bitrate)
	}

	@Test
	fun aSingleBurstCannotOverruleTheAverageButTwoWindowsCan() {
		load(SLOW_BYTES_PER_100_MS, 0, 1_500)
		line.ended()
		load(FAST_BYTES_PER_100_MS, 1_500, 1_800)
		assertEquals(250_000L, line.estimate(250_000))
		line.ended()
		load(FAST_BYTES_PER_100_MS, 1_800, 2_100)
		assertEquals(20_000_000L, line.estimate(250_000))
		line.ended()
		load(SLOW_BYTES_PER_100_MS, 2_100, 3_600)
		assertEquals(250_000L, line.estimate(20_000_000))
	}

	@Test
	fun theDropTo250KilobitIsKnownWhileThePieceStillLoads() {
		load(FAST_BYTES_PER_100_MS, 0, 3_000)
		line.ended()
		assertEquals(20_000_000, line.bitrate)
		assertFalse(line.isTooSlowFor(fullHd, 3_000))

		load(SLOW_BYTES_PER_100_MS, 3_000, 4_500)
		assertEquals(250_000, line.bitrate)
		assertTrue(line.isTooSlowFor(fullHd, 4_500))
	}

	@Test
	fun aLineThatGivesNothingIsTooSlowWithoutOneByte() {
		load(FAST_BYTES_PER_100_MS, 0, 3_000)
		line.ended()
		line.started(3_000)

		assertFalse(line.isTooSlowFor(fullHd, 3_500))
		assertTrue(line.isTooSlowFor(fullHd, 4_500))
	}

	@Test
	fun aPieceThatIsInBeforeItIsNeededStays() {
		load(SLOW_BYTES_PER_100_MS, 0, 1_500)
		val small = LoadingPiece(bitrate = 200_000, durationSeconds = 6.0, bufferedAheadSeconds = 10.0)
		assertFalse(line.isTooSlowFor(small, 1_500))

		val almostIn = fullHd.copy(loadedBytes = 3_700_000)
		assertFalse(line.isTooSlowFor(almostIn, 1_500))
	}
}
