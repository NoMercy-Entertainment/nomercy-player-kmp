// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import kotlin.test.Test

class ShortSlotsTest {
	private var nowNs = 1_000_000_000L
	private val emitted = mutableListOf<Long>()

	@Test
	fun checkShortSlots() {
		val q = OutputTimes({ nowNs }, emitted::add)

		fun prime() {
			q.reset()
			q.advance(0L, true, 1f)
			q.offer(0L)
			q.offer(41_708L)
			q.advance(15_000L, true, 1f)
			q.requested(916_666_667L)
			q.requested(950_000_000L)
			q.requested(1_000_000_000L)
			q.offer(83_417L)
			emitted.clear()
		}
		prime()
		nowNs = 1_018_000_000L
		check(q.nextCheckUs(45_000L, 1f, 10_000L) == 4_000L)
		nowNs = 1_025_000_000L
		q.advance(48_416L, true, 1f)
		check(emitted.isEmpty())
		q.advance(48_417L, true, 1f)
		check(emitted == listOf(83_417L))
		prime()
		q.requested(-1L)
		q.advance(55_000L, true, 1f)
		check(emitted.isEmpty())
		prime()
		q.advance(55_000L, false, 1f)
		check(emitted == listOf(83_417L))
		q.advance(55_000L, true, 1f)
		q.offer(125_125L)
		q.advance(95_000L, true, 1f)
		check(emitted == listOf(83_417L))
		q.advance(98_125L, true, 1f)
		check(emitted == listOf(83_417L, 125_125L))
		prime()
		q.requested(1_033_333_333L)
		nowNs = 1_060_000_000L
		check(q.nextCheckUs(48_417L, 1f, 10_000L) == 5_000L)
		nowNs = 1_064_583_332L
		q.advance(48_417L, true, 1f)
		check(emitted.isEmpty())
		nowNs++
		q.advance(48_417L, true, 1f)
		check(emitted == listOf(83_417L))
		prime()
		q.requested(1_050_000_000L) // Repeated long slots are not alternating.
		q.advance(55_000L, true, 1f)
		check(emitted.isEmpty())
	}

	@Test
	fun checkSubmittedSeek() {
		val watch = FilmOutputWatch(OutputTimes {})
		val first = 2_002_000L
		val next = 2_043_708L

		fun eligible(
			position: Long = 2_000_000L,
			speed: Float = 1f,
		) = watch.canStartSeek(position, speed)
		// The second processed callback took 31 ms in the recorded v51 seek.
		// The media clock can run while GL finishes the submitted successor.
		watch.submit(first)
		watch.submit(next)
		check(!eligible())
		watch.available(first)
		check(eligible())
		check(!eligible(-1L))
		check(!eligible(first - 42_000L))
		check(!eligible(first + 1L))
		for (speed in listOf(0f, 0.5f, 1.5f, Float.NaN)) check(!eligible(speed = speed))
		check(!watch.waiting(next - 1L, true, 1f, 10L))
		check(!watch.waiting(next, true, 1f, 11L))
		check(watch.waiting(next + 100_000L, true, 1f, 111L))
		check(!eligible())
		check(watch.available(next))
		check(!eligible())
		watch.reset()
		check(!eligible())
		for (delta in listOf(0L, 33_333L, 41_499L, 42_001L, 83_416L)) {
			watch.reset()
			watch.available(first)
			check(!eligible())
			watch.submit(first + delta)
			check(!eligible())
		}
		watch.reset()
		watch.submit(first)
		watch.available(first)
		watch.submit(next)
		check(eligible(first))
		watch.reset()
		watch.submit(next)
		check(!eligible())
	}

	private val previous = 52L * 1_001_000L / 24L
	private val next = 53L * 1_001_000L / 24L
	private val tick = 2_203_000L

	@Test
	fun checkGraphDeadline() {
		val watch = FilmOutputWatch(OutputTimes {})

		fun delay(
			position: Long,
			speed: Float = 1f,
			normal: Long = 10_000L,
		) = watch.nextCheckUs(position, speed, normal)
		// The v50 trace has an empty output queue with a submitted 2210 ms
		// picture. Waiting for the regular tick can carry the clock past it.
		val queue = OutputTimes {}
		queue.advance(tick, true, 1f)
		val normal = queue.nextCheckUs(tick, 1f, 10_000L)
		check(normal == 10_000L)
		check(delay(tick) == normal)
		watch.available(previous)
		check(delay(tick) == normal)
		watch.submit(next)
		check(delay(tick) == 8_000L)
		check(delay(next - 2_000L) == 2_000L)
		check(delay(next - 1L) == 1_000L)
		check(delay(tick, normal = 3_600L) == 3_600L)
		check(delay(tick, normal = 0L) == 0L)
		check(delay(tick, normal = -1L) == -1L)
		check(delay(previous - 1L) == normal)
		for (speed in listOf(0f, 0.5f, 2f, Float.NaN)) check(delay(tick, speed) == normal)
		// Merely requesting a check cannot mark an early return as a hold.
		check(!watch.available(next))
		check(delay(tick) == normal)
		watch.submit(next + 41_708L)
		check(delay(next + 40_000L) == 2_000L)
		watch.reset()
		check(delay(next + 40_000L) == normal)
		watch.available(previous)
		watch.submit(next + 10_000L)
		check(delay(next + 9_000L) == normal)
		watch.reset()
		watch.available(previous)
		watch.submit(next)
		check(delay(next) == 1_000L)
		check(!watch.waiting(next, true, 1f, 0L))
		check(delay(next + 1_000L) == normal)
		check(watch.waiting(next + 100_000L, true, 1f, 100L))
		check(delay(next) == normal)
		check(!watch.waiting(next, false, 1f, 5_600L))
		check(delay(next) == normal)
	}
}
