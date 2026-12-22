// Copyright (c) NoMercy Entertainment. SPDX-License-Identifier: Apache-2.0
package tv.nomercy.player.core.ports

/** Playback looper only. Never change media time, frame order or the audio clock. */
internal class FilmRestart {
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
		if (period == 0L || due - now !in 1L..period + 2_000_000L || carry != 0L || stopped != 0L) {
			reset()
			return
		}
		stopped = now
	}

	fun start(now: Long) {
		if (stopped == 0L || now - stopped < 100_000_000L || started != 0L) {
			reset()
			return
		}
		started = now
	}

	fun announce(ptsUs: Long, target: Long, now: Long, clockUs: Long): Long {
		if (target <= 0L || target <= due || ptsUs < 0L || stopped != 0L && started == 0L) {
			reset()
			return target
		}
		val continuous = pts != Long.MIN_VALUE && ptsUs - pts in 41_500L..42_000L
		val delta = if (continuous) target - due else 0L
		// Media3 normally targets a swap before the picture's PTS. A
		// picture already early by most of a refresh is usually followed
		// by a long slot. Advancing it again can create a four-vsync gap.
		val aheadUs = ptsUs - clockUs
		val earlyNs = aheadUs * 1000L - (target - now)
		val shift = when {
			!continuous -> 0L
			started != 0L && clockUs >= 0L && aheadUs in 1L..100_000L &&
				earlyNs in -2_000_000L..(period * 3 / 4) &&
				now >= started && now - started < 50_000_000L &&
				target - started in 1L..80_000_000L -> {
				// A scheduled picture crossed pause. Rejoin within the
				// normal three refreshes, moving at most half a refresh.
				minOf((target - started - 3 * period).coerceAtLeast(0L), period / 2)
			}
			// Recover on the next short interval. Do not stretch a long
			// interval into four refreshes to make up the difference.
			carry > 0L && delta in 49_500_000L..51_000_000L -> carry
			else -> 0L
		}.coerceAtMost((target - now - 16_000_000L).coerceAtLeast(0L))
		carry = if (started != 0L) shift else 0L
		// The last picture can cross pause on either half of the 2:3 cycle.
		val alternating = (step in 33_000_000L..34_000_000L && delta in 49_500_000L..51_000_000L) ||
			(step in 49_500_000L..51_000_000L && delta in 33_000_000L..34_000_000L)
		period = if (alternating) (step + delta) / 5 else 0L
		step = delta
		pts = ptsUs
		due = target
		stopped = 0L
		started = 0L
		adjusted = target - shift
		return adjusted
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
