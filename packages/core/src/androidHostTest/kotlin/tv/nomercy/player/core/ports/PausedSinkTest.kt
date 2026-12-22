// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import kotlin.test.Test

class PausedSinkTest {
	@Test
	fun checkPausedSink() {
		val sent = mutableListOf<Long>()
		val queue = OutputTimes(announce = sent::add)
		val watch = FilmOutputWatch(queue)

		fun ready(pts: Long) {
			watch.submit(pts)
			watch.available(pts)
			queue.offer(pts)
		}
		// Nokia 8000, run 13753587. Media3 may defer the second picture
		// until the clock advances beyond the first started render pass.
		ready(116_032_583L)
		queue.requested(1L)
		ready(116_074_291L)
		watch.submit(116_116_000L)
		val clock = 116_186_000L
		queue.advance(clock, true, 1f)
		check(sent == listOf(116_032_583L, 116_074_291L))
		check(!watch.waiting(clock, true, 1f, 190L)) { "held the clock with a picture still in Media3" }
		check(watch.nextCheckUs(clock, 1f, 10_000L) == 1_000L)
		queue.requested(-2L) // Dropping a picture also frees its slot.
		check(!watch.waiting(clock, true, 1f, 192L))
		check(watch.waiting(clock + 100_000L, true, 1f, 292L))
		check(watch.available(116_116_000L))
		check(!watch.waiting(clock, false, 1f, 293L))

		// Multiple announcements drained on pause need one decision each.
		ready(116_157_708L)
		ready(116_199_416L)
		queue.advance(clock, false, 1f)
		watch.submit(116_241_125L)
		queue.requested(2L)
		check(!watch.waiting(116_242_000L, true, 1f, 200L))
		queue.requested(3L)
		check(!watch.waiting(116_242_000L, true, 1f, 302L))
		check(watch.waiting(116_342_000L, true, 1f, 402L))

		queue.reset()
		watch.reset()
		ready(0L)
		queue.reset() // Flush discards a frame without a render callback.
		watch.reset()
		ready(0L)
		queue.requested(4L)
		watch.submit(41_708L)
		check(!watch.waiting(41_709L, true, 1f, 500L))
		check(watch.waiting(141_709L, true, 1f, 600L))
	}

	@Test
	fun checkCompletedHold() {
		val watch = FilmOutputWatch(OutputTimes {})

		fun begin() {
			watch.reset()
			watch.submit(0L)
			check(!watch.available(0L))
			watch.submit(41_708L)
			watch.submit(83_417L)
			check(!watch.waiting(41_708L, true, 1f, 0L))
			check(watch.waiting(141_708L, true, 1f, 100L))
			watch.position(41_708L, false, 1f)
		}

		begin()
		check(!watch.available(0L)) // Replay of the previous picture.
		check(watch.waiting(41_708L, false, 1f, 101L))
		check(watch.available(41_708L))
		check(!watch.available(41_708L))
		check(!watch.available(83_417L))
		check(!watch.waiting(83_417L, false, 1f, 102L))

		begin()
		check(!watch.available(83_417L)) // Skipped the held head.
		begin()
		watch.reset()
		check(!watch.available(41_708L))
		begin()
		check(!watch.waiting(41_708L, false, 1f, 5_600L))
		check(!watch.available(41_708L))
		begin()
		check(!watch.waiting(41_708L, true, 1.5f, 101L))
		check(!watch.available(41_708L))

		// While buffering the sink owns the immediate delivery. A wakeup is
		// still needed to recheck readiness, without delivering a second time.
		val delivered = mutableListOf<Long>()
		val q = OutputTimes(announce = delivered::add)
		q.advance(0L, true, 1f)
		check(!q.offer(0L))
		q.advance(41_708L, false, 1f)
		begin()
		val completed = watch.available(41_708L)
		val urgent = q.offer(41_708L)
		check(!urgent && completed)
		q.advance(41_708L, true, 1f)
		check(delivered == listOf(0L, 41_708L))
	}

	@Test
	fun checkRestartHeadroom() {
		val sent = mutableListOf<Long>()
		val q = OutputTimes(announce = sent::add)

		fun begin() {
			q.reset()
			q.advance(0L, true, 1f)
			q.offer(0L)
			q.offer(41_708L)
			q.restarted(0L)
			sent.clear()
		}
		begin()
		check(q.nextCheckUs(5_708L, 1f, 10_000L) == 1_000L)
		q.advance(6_707L, true, 1f)
		check(sent.isEmpty())
		q.advance(6_708L, true, 1f)
		check(sent == listOf(41_708L))
		q.offer(83_417L)
		q.advance(56_416L, true, 1f)
		check(sent == listOf(41_708L))
		q.advance(56_417L, true, 1f)
		check(sent == listOf(41_708L, 83_417L))
		begin()
		q.restarted(41_708L)
		q.advance(6_708L, true, 1f)
		check(sent.isEmpty())
		begin()
		q.advance(6_708L, true, 0.5f)
		q.advance(6_708L, true, 1f)
		check(sent.isEmpty())
		begin()
		q.reset()
		q.advance(0L, true, 1f)
		q.offer(0L)
		q.offer(41_708L)
		q.advance(6_708L, true, 1f)
		check(sent == listOf(0L))
	}
}
