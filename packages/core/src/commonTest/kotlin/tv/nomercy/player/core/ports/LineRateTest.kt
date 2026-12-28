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

	@Test
	fun aSmallFastFileDoesNotMeasureTheLine() {
		line.started(0)
		line.received(20_000, 300)
		assertNull(line.bitrate)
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
