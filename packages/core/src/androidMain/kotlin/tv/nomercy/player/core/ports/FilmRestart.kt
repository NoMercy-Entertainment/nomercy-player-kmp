// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

/** Playback looper only. Never change media time, frame order or the audio clock. */
internal class FilmRestart {
	private companion object {
		const val TOLERANCE_NS = 2_000_000L
		const val MIN_PAUSE_NS = 100_000_000L
		const val RESTART_WINDOW_NS = 50_000_000L
		const val TARGET_WINDOW_NS = 80_000_000L
		const val MIN_LEAD_NS = 16_000_000L
		const val LONG_REFRESHES = 3
		const val CYCLE_REFRESHES = 5
		const val QUARTERS = 4
	}

	var pts = Long.MIN_VALUE
		private set
	private var due = 0L
	private var step = 0L
	private var period = 0L
	private var stopped = 0L
	private var started = 0L
	private var carry = 0L
	private var adjusted = 0L

	fun reset() {
		pts = Long.MIN_VALUE
		due = 0L
		step = 0L
		period = 0L
		stopped = 0L
		started = 0L
		carry = 0L
		adjusted = 0L
	}

	fun stop(now: Long) {
		val pending = period != 0L && due - now in 1L..period + TOLERANCE_NS
		val interrupted = carry != 0L || stopped != 0L
		if (!pending || interrupted) {
			reset()
			return
		}
		stopped = now
	}

	fun start(now: Long) {
		val paused = stopped != 0L && now - stopped >= MIN_PAUSE_NS
		if (!paused || started != 0L) {
			reset()
			return
		}
		started = now
	}

	fun announce(
		ptsUs: Long,
		target: Long,
		now: Long,
		clockUs: Long,
	): Long {
		if (discontinuous(ptsUs, target)) {
			reset()
			return target
		}
		val continuous = pts != Long.MIN_VALUE && FilmCadence.adjacent(pts, ptsUs)
		val delta = if (continuous) target - due else 0L
		val shift = if (continuous) adjustment(ptsUs, target, now, clockUs) else 0L
		carry = if (started != 0L) shift else 0L
		// The last picture can cross pause on either half of the 2:3 cycle.
		period = if (FilmCadence.alternatingNs(step, delta)) (step + delta) / CYCLE_REFRESHES else 0L
		step = delta
		pts = ptsUs
		due = target
		stopped = 0L
		started = 0L
		adjusted = target - shift
		return adjusted
	}

	private fun discontinuous(
		ptsUs: Long,
		target: Long,
	): Boolean {
		val invalid = target <= 0L || target <= due
		val paused = stopped != 0L && started == 0L
		val discontinuity = ptsUs < 0L || paused
		return invalid || discontinuity
	}

	// Advancing an already early picture can create a four-refresh gap.
	private fun adjustment(
		ptsUs: Long,
		target: Long,
		now: Long,
		clockUs: Long,
	): Long {
		val aheadUs = ptsUs - clockUs
		val earlyNs = aheadUs * FilmCadence.NS_PER_US - (target - now)
		val validClock = clockUs >= 0L && aheadUs in 1L..FilmCadence.MAX_SAMPLE_AGE_US
		val canRejoin = validClock && restartWindow(now, target, earlyNs)
		val shift =
			when {
				canRejoin -> {
					val excess = target - started - LONG_REFRESHES * period
					minOf(excess.coerceAtLeast(0L), period / 2)
				}
				carry > 0L && target - due in FilmCadence.longNs -> carry
				else -> 0L
			}
		return shift.coerceAtMost((target - now - MIN_LEAD_NS).coerceAtLeast(0L))
	}

	private fun restartWindow(
		now: Long,
		target: Long,
		earlyNs: Long,
	): Boolean {
		val resumed = started != 0L && now >= started
		val recent = resumed && now - started < RESTART_WINDOW_NS
		val inRange = target - started in 1L..TARGET_WINDOW_NS
		val timely = earlyNs in -TOLERANCE_NS..(period * LONG_REFRESHES / QUARTERS)
		return recent && inRange && timely
	}

	fun consume(target: Long): Long {
		if (target != due || adjusted <= 0L) {
			reset()
			return target
		}
		val result = adjusted
		adjusted = 0L
		return result
	}
}
