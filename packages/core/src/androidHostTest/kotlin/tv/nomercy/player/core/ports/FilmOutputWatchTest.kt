// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import kotlin.test.Test

class FilmOutputWatchTest {
	private val watch = FilmOutputWatch(OutputTimes {})

	private fun waiting(
		position: Long = 120_000L,
		now: Long = 100L,
		playing: Boolean = true,
		speed: Float = 1f,
	) = watch.waiting(position, playing, speed, now)

	private fun stall() {
		watch.reset()
		watch.submit(0L)
		watch.available(0L)
		watch.submit(41_708L)
	}

	// A real 24000/1001 stream, by picture number.
	private fun filmPts(picture: Long) = picture * 1_001_000L / 24L

	@Test
	fun checkFilmOutputWatch() {
		checkAStall()
		checkTheGapSizes()
		checkADecoderLead()
		checkRepeatedPauses()
		checkTheTimerIsInvalidated()
	}

	private fun checkAStall() {
		check(!waiting())
		watch.submit(0L)
		check(!waiting())
		watch.available(0L)
		check(!waiting())
		stall()
		check(!waiting(41_707L))
		check(!waiting(playing = false))
		check(!waiting(speed = 1.25f))
		check(!waiting(41_708L, now = 0L))
		check(!waiting(141_708L, now = 99L))
		check(!waiting(141_707L, now = 100L))
		check(waiting(141_708L))
		check(waiting(now = 5_599L, playing = false))
		check(!waiting(now = 5_600L, playing = false))
		check(!waiting(now = 6_000L))
		watch.available(41_708L)
		check(!waiting(now = 7_000L))
	}

	private fun checkTheGapSizes() {
		stall()
		check(!waiting(now = 0L))
		check(waiting(141_708L))
		watch.available(0L)
		check(waiting(now = 101L, playing = false))
		watch.available(41_708L)
		check(!waiting(now = 102L))
		watch.submit(83_417L)
		check(!waiting(160_000L, 103L))
		check(waiting(260_000L, 203L))
		watch.reset()
		check(!waiting())
		stall()
		check(!waiting(now = 0L))
		check(waiting(141_708L))
		watch.submit(1L)
		check(!waiting(playing = false))
		for (delta in listOf(33_333L, 40_000L, 41_499L, 42_001L, 100_000L, 4_000_000L)) {
			watch.reset()
			watch.available(0L)
			watch.submit(delta)
			check(!waiting(delta + 1_000_000L))
		}
	}

	private fun checkADecoderLead() {
		watch.reset()
		for (index in 0L..5L) watch.submit(filmPts(index))
		for (picture in 0L..120_000L) {
			watch.available(filmPts(picture))
			watch.submit(filmPts(picture + 6))
			check(!waiting(filmPts(picture + 1) - 1L, filmPts(picture) / 1000L))
		}
	}

	private fun checkRepeatedPauses() {
		// Model the repeated pause sites in Nokia 8010 E10 (7939808130).
		// Durations here are synthetic. The device report gave no individual
		// raw callback times. Exercise both clocks and an isolated late poll.
		for (second in listOf(
			161.8,
			185.9,
			217.2,
			233.5,
			244.6,
			255.9,
			272.0,
			303.3,
			319.7,
			344.4,
			390.8,
		)) {
			checkOnePause((second * 24 / 1.001).toLong())
		}
	}

	private fun checkOnePause(picture: Long) {
		watch.reset()
		watch.available(filmPts(picture - 7))
		for (index in picture - 6 until picture) {
			watch.position(filmPts(index) - 52_000L, true, 1f)
			watch.submit(filmPts(index))
			watch.available(filmPts(index))
		}
		val due = filmPts(picture)
		watch.submit(due)
		check(!waiting(due - 16_000L, 0L))
		check(!waiting(due, 16L))
		check(!waiting(due + 29_000L, 45L))
		check(!watch.available(due))
		watch.submit(filmPts(picture + 1))
		check(!waiting(filmPts(picture + 1) + 142_787L, 200L))
		check(!watch.available(filmPts(picture + 1)))
	}

	private fun checkTheTimerIsInvalidated() {
		// A pause, speed change, new output or flush must invalidate the timer.
		stall()
		check(!waiting(50_000L, 0L))
		watch.position(50_000L, false, 1f)
		check(!waiting(151_000L, 101L))
		check(!waiting(152_000L, 102L, speed = 1.5f))
		check(!waiting(252_000L, 202L))
		check(!watch.available(83_417L))
		watch.submit(125_125L)
		check(!waiting(352_000L, 302L))
		watch.reset()
		stall()
		check(!waiting(452_000L, 402L))
		check(waiting(552_000L, 502L))
		// A paused or blocked decoder must not retain an unbounded queue.
		stall()
		repeat(1000) { watch.submit(filmPts(it + 2L)) }
		check(!waiting(50_000_000L))
	}

	@Test
	fun checkSustainedOverload() {
		val watch = FilmOutputWatch(OutputTimes {})

		fun pts(n: Int) = n * 1_001_000L / 24L

		fun overload(
			first: Int,
			last: Int,
		): Int {
			var holds = 0
			for (i in first..last) {
				val due = pts(i)
				val now = i * 120L
				watch.submit(due)
				watch.position(due, true, 1f)
				check(!watch.waiting(due, true, 1f, now))
				if (watch.waiting(due + 100_000L, true, 1f, now + 100)) {
					holds++
					check(watch.waiting(due, false, 1f, now + 105))
					watch.position(due, false, 1f)
					check(watch.available(due))
				} else {
					check(watch.nextCheckUs(due, 1f, 10_000L) == 10_000L)
					check(!watch.available(due))
				}
			}
			return holds
		}

		watch.available(0L)
		val stops = overload(1, 240)
		check(stops == 2) { "240 sustained stalls triggered $stops readiness holds" }
		for (i in 241..252) {
			watch.submit(pts(i))
			watch.position(pts(i) - 25_000L, true, 1f)
			watch.available(pts(i))
		}
		check(overload(253, 260) == 2)
		watch.reset()
		watch.available(0L)
		check(overload(1, 1) == 1)
	}
}
