// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import kotlin.test.Test

class OutputTimesTest {
	private val delivered = mutableListOf<Long>()
	private val output = OutputTimes(announce = delivered::add)

	private fun expect(vararg expected: Long) {
		check(delivered == expected.toList()) { "expected=${expected.toList()} actual=$delivered" }
		delivered.clear()
	}

	// One queue through all three parts: each starts where the one before it ends.
	@Test
	fun queueOrderingAndDeadlines() {
		checkWakeupDeadlines()
		checkPausesAndResets()
		checkSpeedAndDrain()
	}

	private fun checkWakeupDeadlines() {
		check(output.nextCheckUs(0L, 1f, 10_000L) == 10_000L)
		output.advance(0L, true, 1f)
		output.offer(0L)
		output.offer(41_708L)
		output.offer(83_417L)
		expect(0L)
		check(output.nextCheckUs(0L, 1f, 10_000L) == 10_000L)
		check(output.nextCheckUs(10_000L, 1f, 10_000L) == 5_000L)
		check(output.nextCheckUs(10_000L, 1f, 3_000L) == 3_000L)
		check(output.nextCheckUs(14_707L, 1f, 10_000L) == 1_000L)
		check(output.nextCheckUs(14_708L, 1f, 10_000L) == 1_000L)
		check(output.nextCheckUs(14_708L, 1f, 0L) == 0L)
		check(output.nextCheckUs(-1L, 1f, 10_000L) == 10_000L)
		check(output.nextCheckUs(14_707L, Float.NaN, 10_000L) == 10_000L)
		output.advance(14_707L, true, 1f)
		expect()
		output.advance(14_708L, true, 1f)
		expect(41_708L)
		output.advance(56_417L, true, 1f)
		expect(83_417L)
	}

	private fun checkPausesAndResets() {
		output.offer(3_503_500L)
		output.offer(3_545_208L)
		output.advance(3_505_000L, true, 1f)
		expect(3_503_500L)
		output.advance(3_505_000L, false, 1f)
		expect(3_545_208L)
		output.advance(3_505_000L, true, 1f)
		expect()

		output.offer(4_000_000L)
		output.reset()
		output.advance(2_000_000L, false, 1f)
		output.offer(2_002_000L)
		output.offer(2_043_708L)
		expect(2_002_000L, 2_043_708L)
		output.advance(2_000_000L, true, 1f)
		output.offer(2_085_417L)
		output.reset()
		output.advance(50_000_000L, true, 1f)
		output.offer(50_091_000L)
		expect(50_091_000L)
	}

	private fun checkSpeedAndDrain() {
		output.offer(50_133_000L)
		output.advance(50_100_000L, true, 1f)
		expect()
		check(output.nextCheckUs(50_070_000L, 2f, 10_000L) == 5_000L)
		output.advance(50_100_000L, true, 2f)
		expect(50_133_000L)
		output.offer(50_175_000L)
		output.advance(50_160_000L, true, 0.5f)
		expect()
		output.advance(50_162_000L, true, 0.5f)
		expect(50_175_000L)

		output.offer(50_200_000L)
		output.offer(50_200_000L)
		output.offer(50_232_000L)
		output.advance(50_400_000L, true, 1f)
		expect(50_200_000L, 50_200_000L, 50_232_000L)

		output.offer(51_000_000L)
		output.advance(-1L, true, 1f)
		output.offer(52_000_000L)
		expect(51_000_000L, 52_000_000L)
		output.advance(54_000_000L, true, 1f)
		output.offer(55_000_000L)
		output.drain()
		output.drain()
		expect(55_000_000L)
	}

	@Test
	fun checkVsyncDropLoop() {
		val timing = FilmDropTiming()
		val period = 1_001_000_000L / 24
		val offset = period * 80 / 100
		var before = 0
		var after = 0
		// Same phase for 94 s on a matched panel. Force sees a frame due
		// now, but drop sees the previous submission deadline on every tick.
		for (index in 1L..2254L) {
			val vsync = index * period
			val now = vsync + index % 4 * 1_000_000L
			val raw = (vsync - now) / 1000
			val aligned = (vsync - offset - now) / 1000
			check(raw >= -30_000L)
			timing.sampled(raw, true)
			if (aligned < -30_000L) before++
			if (timing.consume(aligned) < -30_000L) after++
		}
		check(before == 2254 && after == 0)
		check(timing.consume(-45_000L) == -45_000L)
		timing.sampled(-31_000L, true)
		check(timing.consume(-65_000L) < -30_000L)
		timing.sampled(-31_000L, true)
		check(timing.consume(-22_000L) == -22_000L)
		timing.sampled(0L, false)
		check(timing.consume(-33_000L) == -33_000L)
		timing.sampled(1_000L, true)
		timing.reset()
		check(timing.consume(-33_000L) == -33_000L)
	}

	// Exercise the actual output queue and its wakeup requests, with a
	// simulated renderer loop, not a simulation of Android display times.

	@Test
	fun checkGraphWakeup() {
		val delivered = mutableListOf<Long>()
		var nowNs = 0L
		val queue = OutputTimes({ nowNs }, delivered::add)

		fun begin(
			positionUs: Long,
			speed: Float = 1f,
		) {
			queue.reset()
			delivered.clear()
			queue.advance(positionUs, true, speed)
			check(!queue.offer(0L))
			check(delivered == listOf(0L))
		}

		begin(0L)
		nowNs = 4_707_000L
		check(!queue.offer(41_708L)) // More than one normal playback interval left.
		begin(0L)
		nowNs += 4_708_000L
		check(queue.offer(41_708L))
		check(!queue.offer(83_417L)) // No second wake for the same head.
		check(delivered == listOf(0L))
		queue.advance(14_707L, true, 1f)
		check(delivered == listOf(0L))
		queue.advance(14_708L, true, 1f)
		check(delivered == listOf(0L, 41_708L))

		// A tardy callback can arrive between synchronous playback ticks.
		// Time alone cannot advance the authoritative player position.
		begin(6_120_000L)
		nowNs += 62_000_000L
		check(queue.offer(6_172_833L))
		queue.advance(6_120_000L, true, 1f)
		check(delivered == listOf(0L))
		queue.advance(6_182_000L, true, 1f)
		check(delivered == listOf(0L, 6_172_833L))
		check(queue.offer(6_214_542L))
		queue.reset()
		queue.advance(0L, false, 1f)
		check(!queue.offer(2_002_000L))
		check(!queue.offer(2_043_708L))
		check(delivered == listOf(0L, 6_172_833L, 2_002_000L, 2_043_708L))

		begin(0L, 2f)
		check(queue.offer(74_000L))
		begin(0L, 0.5f)
		nowNs += 10_000_000L
		check(!queue.offer(24_000L))
		begin(0L)
		queue.advance(0L, false, 1f)
		check(!queue.offer(41_708L))
		check(delivered == listOf(0L, 41_708L))
	}
}
