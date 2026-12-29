// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import kotlin.test.Test

class FilmRestartTest {
	private val clock = FilmRestart()
	private val base = 1_000_000_000L
	private val pause = base - 15_000_000L
	private val resume = pause + 4_000_000_000L
	private val first = resume + 62_000_000L
	private val pts = 125_125L

	private data class Replay(
		val held: Long,
		val stop: Long,
		val start: Long,
		val now: Long,
		val target: Long,
		val position: Long,
		val expected: Long,
	)

	private fun frame(
		mediaUs: Long,
		target: Long,
		now: Long = target - 40_000_000L,
	): Long {
		val announced = clock.announce(mediaUs, target, now, mediaUs - (target - now) / 1000)
		check(clock.consume(target) == announced)
		return announced
	}

	private fun prepare(
		period: Long = 16_666_666L,
		heldAt: Long = pause,
	) {
		clock.reset()
		check(frame(0, base - period * 5) == base - period * 5)
		check(frame(41_708, base - period * 3) == base - period * 3)
		check(frame(83_417, base) == base)
		clock.stop(heldAt)
	}

	private fun replay(run: Replay) {
		clock.reset()
		frame(3_461_791L, run.held - 83_333_330L)
		frame(3_503_500L, run.held - 33_333_332L)
		frame(3_545_208L, run.held)
		clock.stop(run.stop)
		clock.start(run.start)
		check(clock.announce(3_586_916L, run.target, run.now, run.position) == run.expected)
		check(clock.consume(run.target) == run.expected)
	}

	// Two 1080p pauses on a 60 Hz display. Time is in ns, PTS and clock in us.
	@Test
	fun recordedPausesKeepTheirReleaseTimes() {
		replay(
			Replay(
				88_257_486_072L,
				88_247_515_400L,
				92_247_833_800L,
				92_261_624_500L,
				92_307_485_910L,
				3_533_000L,
				92_299_152_577L,
			),
		)
		// Already early by 16.26 ms. The release time must stay untouched.
		replay(
			Replay(
				114_474_151_690L,
				114_466_902_100L,
				118_470_547_000L,
				118_493_496_000L,
				118_524_151_528L,
				3_540_000L,
				118_524_151_528L,
			),
		)
	}

	private fun reverse(
		period: Long,
		preceding: Long = 3,
		last: Long = 2,
	) {
		clock.reset()
		frame(0, base - period * (preceding + last))
		frame(41_708, base - period * last)
		frame(83_417, base)
		clock.stop(pause)
		clock.start(resume)
	}

	@Test
	fun aPauseWithoutAPrerolledRunMovesOnlyTheFirstFrameEarlier() {
		for (period in listOf(16_666_666L, 16_683_333L)) {
			reverse(period)
			val early = first - period / 2
			check(frame(pts, first) == early)
			check(frame(pts + 41_708, first + period * 3) == early + period * 3)
			check(frame(pts + 83_417, first + period * 5) == first + period * 5)
			reverse(period)
			check(frame(pts, first) == early)
			check(frame(pts + 41_708, first + period * 2) == first + period * 2)
			for (same in 2L..3L) {
				reverse(period, same, same)
				check(frame(pts, first) == first)
			}
			reverse(period)
			check(clock.announce(pts, first, resume + 15_000_000L, pts - 61_000L) == first)
			check(clock.consume(first) == first)
			reverse(period)
			check(frame(pts, first, first - 15_999_999L) == first)
			reverse(period)
			check(frame(pts + 41_708, first) == first)
		}
	}

	@Test
	fun aHeldPictureIsFollowedByAnEvenCadence() {
		for (period in listOf(16_666_666L, 16_683_333L)) {
			prepare(period)
			clock.start(resume)
			val early = first - period / 2
			check(frame(pts, first) == early)
			check(frame(pts + 41_708, first + period * 2) == first + period * 2)
			prepare(period)
			clock.start(resume)
			check(frame(pts, first) == early)
			check(frame(pts + 41_708, first + period * 3) == early + period * 3)
			check(frame(pts + 83_417, first + period * 5) == first + period * 5)
			prepare(period)
			clock.start(resume)
			check(frame(pts, resume + period * 3) == resume + period * 3)
			prepare(period)
			clock.start(resume)
			check(frame(pts, resume + period * 3 + 1) == resume + period * 3)
		}
	}

	@Test
	fun aRestartThatIsNotClearIsLeftAlone() {
		prepare()
		clock.start(resume)
		check(frame(pts, first, first - 17_000_000L) == first - 1_000_000L)
		prepare()
		clock.start(resume)
		check(frame(pts, first, first - 15_999_999L) == first)
		prepare()
		clock.start(resume)
		check(frame(pts, resume + 81_000_000L) == resume + 81_000_000L)
		for (invalidStop in listOf(base, base + 1, base - 30_000_000L)) {
			prepare(heldAt = invalidStop)
			clock.start(resume)
			check(frame(pts, first) == first)
		}
		for (period in listOf(8_333_333L, 20_000_000L, 41_666_667L)) {
			prepare(period)
			clock.start(resume)
			check(frame(pts, first) == first)
		}
	}

	@Test
	fun anInterruptedRestartIsForgotten() {
		for (operation in 0..7) {
			prepare()
			when (operation) {
				0 -> clock.reset()
				1 -> clock.stop(pause)
				2 -> clock.start(resume)
				3 -> frame(0, 0)
				4 -> frame(pts, base + 33_333_333L)
				5 -> clock.consume(-1)
				6 -> clock.start(pause + 99_999_999L)
				7 -> clock.consume(base)
			}
			clock.start(resume)
			check(frame(pts, first) == first)
		}
		for (discontinuity in listOf(-1L, 0L, 83_417L, 100_000L, 166_833L)) {
			prepare()
			clock.start(resume)
			check(frame(discontinuity, first) == first)
		}
	}

	@Test
	fun theClockPositionDecidesWhetherAFrameMoves() {
		prepare()
		clock.start(resume)
		check(clock.announce(pts, first, resume + 15_000_000L, pts - 47_000L) < first)
		check(clock.consume(first + 1) == first + 1)
		check(clock.consume(first) == first)
		for (us in listOf(-1L, pts, pts + 1, pts - 47_000L - 14_000L)) {
			prepare()
			clock.start(resume)
			check(clock.announce(pts, first, resume + 15_000_000L, us) == first)
			check(clock.consume(first) == first)
		}
		for (us in listOf(12_499L, 12_500L, 12_501L)) {
			prepare()
			clock.start(resume)
			val actual = clock.announce(pts, first, resume + 15_000_000L, pts - 47_000L - us)
			check((actual < first) == (us <= 12_499L))
			check(clock.consume(first) == actual)
		}
	}
}
