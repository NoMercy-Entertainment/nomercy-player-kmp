// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

/**
 * Media3 1.9 evaluates forced release before vsync alignment, then checks
 * for a drop after alignment. At 23.976 Hz the 80% submission offset is
 * 33.37 ms, larger than its 30 ms lateness threshold. A whole sequence
 * can therefore be dropped without ever qualifying for forced release.
 * Pair the two probes for one decision on the playback looper. Keep the
 * scheduled target unchanged and require lateness on both clocks.
 */
internal class FilmDropTiming {
	private var beforeAlignment = Long.MIN_VALUE

	fun reset() {
		beforeAlignment = Long.MIN_VALUE
	}

	fun sampled(
		earlyUs: Long,
		eligible: Boolean,
	) {
		beforeAlignment = if (eligible) earlyUs else Long.MIN_VALUE
	}

	fun consume(alignedUs: Long): Long {
		val lead = maxOf(beforeAlignment, alignedUs)
		reset()
		return lead
	}
}

/** Confined to Media3's playback looper. The graph owns all frame bytes. */
internal class OutputTimes(
	private val nanoTime: () -> Long = System::nanoTime,
	private val announce: (Long) -> Unit,
) {
	private val pending = ArrayDeque<Long>()

	// A picture handed to Media3 still occupies the graph until the sink
	// renders or drops it. Redraws and pre-flush callbacks bypass this queue.
	private var announced = 0
	val awaitingDecision: Boolean get() = announced > 0

	private fun send(ptsUs: Long) {
		announced++
		announce(ptsUs)
	}

	private companion object {
		const val HORIZON_US = 27_000L
		const val MAX_LEAD_US = 35_000L
		const val PLAYBACK_INTERVAL_US = 10_000.0
		const val FIVE_EIGHTHS_NS_PER_US = 625L
	}

	private var first = true
	private var restartPtsUs: Long? = null

	// The restarted picture may already be in the sink after a pause.
	// For its direct successor, retain the usual maximum film lead even
	// while there are too few fresh targets to predict a 2:3 cadence.
	fun restarted(ptsUs: Long) {
		if (running) restartPtsUs = ptsUs
	}

	private var running = false
	private var sampledNs = 0L
	private var sampledUs = 0L
	private var sampledSpeed = 1f

	// A film at 23.976/24 fps on 59.94/60 Hz alternates two and three
	// refreshes per picture. Predict the next swap only after observing
	// both lengths in sequence in Media3's actual target timestamps.
	private var targetNs = 0L
	private var previousStepUs = 0L
	private var slotDeadlineNs = 0L
	private var previousPtsUs: Long? = null

	private fun forgetTargets() {
		targetNs = 0L
		previousStepUs = 0L
		slotDeadlineNs = 0L
		previousPtsUs = null
		restartPtsUs = null
	}

	fun requested(ns: Long) {
		if (announced > 0) announced--
		if (!running || ns <= targetNs) {
			forgetTargets()
			return
		}
		val stepUs = if (targetNs > 0) (ns - targetNs) / FilmCadence.NS_PER_US else 0L
		val alternating = FilmCadence.alternatingUs(previousStepUs, stepUs)
		// Allow the swap the last 3/8 of the expected slot. Media3 still
		// selects the presentation time and the usual lead cap applies.
		slotDeadlineNs = if (alternating) ns + previousStepUs * FIVE_EIGHTHS_NS_PER_US else 0L
		previousStepUs = stepUs
		targetNs = ns
	}

	private fun untilDueUs(
		ptsUs: Long,
		positionUs: Long,
		speed: Float,
	): Double {
		val ahead = (ptsUs - positionUs) / speed.toDouble()
		val regular = ahead - HORIZON_US
		if (speed != 1f) return regular
		if (FilmCadence.adjacent(restartPtsUs, ptsUs)) return ahead - MAX_LEAD_US
		val predict = slotDeadlineNs != 0L && FilmCadence.adjacent(previousPtsUs, ptsUs)
		val slot = if (predict) (slotDeadlineNs - nanoTime()).toDouble() / FilmCadence.NS_PER_US else regular
		// Bound the extra lead to 8 ms even after a scheduling stall.
		// Leave the normal deadline alone if the slot is still far away.
		return minOf(regular, maxOf(ahead - MAX_LEAD_US, slot))
	}

	fun reset() {
		forgetTargets()
		pending.clear()
		announced = 0
		first = true
		running = false
	}

	// The sink already wakes Media3 when we announce a frame. A callback
	// held here is invisible to the sink until the next render pass.
	// Ask for one earlier pass only when a new head needs attention within
	// the normal 10 ms playback interval. Never use this estimate to draw.
	fun offer(ptsUs: Long): Boolean {
		if (first || !running) {
			first = false
			send(ptsUs)
			return false
		}
		pending.addLast(ptsUs)
		if (pending.size > 1) return false
		val elapsedUs = (nanoTime() - sampledNs).coerceAtLeast(0L) / FilmCadence.NS_PER_US
		val estimate = sampledUs + (elapsedUs * sampledSpeed.toDouble()).toLong()
		return untilDueUs(ptsUs, estimate, sampledSpeed) <= PLAYBACK_INTERVAL_US
	}

	fun drain() {
		forgetTargets()
		while (pending.isNotEmpty()) send(pending.removeAt(0))
	}

	// Media3 truncates this duration to whole milliseconds. Ask it to
	// revisit the nearest pending frame at the first millisecond in range.
	// Preserve earlier decoder deadlines and never request a spin loop.
	fun nextCheckUs(
		positionUs: Long,
		speed: Float,
		normalUs: Long,
	): Long {
		val pts = pending.firstOrNull() ?: return normalUs
		val active = running && positionUs >= 0
		if (!active || !FilmCadence.validSpeed(speed)) return normalUs
		val remaining = untilDueUs(pts, positionUs, speed)
		return if (remaining >= normalUs) normalUs else roundedDelayUs(remaining, normalUs)
	}

	private fun roundedDelayUs(
		remaining: Double,
		normalUs: Long,
	): Long {
		val waitMs =
			kotlin.math
				.ceil(remaining / FilmCadence.US_PER_MS)
				.toLong()
				.coerceAtLeast(1L)
		return minOf(normalUs, waitMs * FilmCadence.US_PER_MS)
	}

	fun advance(
		positionUs: Long,
		playing: Boolean,
		speed: Float,
	) {
		running = playing && positionUs >= 0 && FilmCadence.validSpeed(speed)
		if (!running) {
			// Media3 owns paused output and retimes it on the next start.
			drain()
			return
		}
		sampledNs = nanoTime()
		sampledUs = positionUs
		sampledSpeed = speed
		if (speed != 1f) forgetTargets()
		while (pending.isNotEmpty() && untilDueUs(pending.first(), positionUs, speed) <= 0.0) {
			val pts = pending.removeAt(0)
			restartPtsUs = null
			previousPtsUs = pts
			slotDeadlineNs = 0L
			send(pts)
		}
	}
}
