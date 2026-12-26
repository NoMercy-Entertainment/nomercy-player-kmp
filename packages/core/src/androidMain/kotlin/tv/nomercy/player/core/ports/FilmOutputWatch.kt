// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

/**
 * Media3's playback looper owns both callbacks. A decoder submission alone
 * does not mean the graph produced a picture. Only hold the player when an
 * actual adjacent film picture is outstanding and overdue. Never block GL.
 */
internal class FilmOutputWatch(
	private val queue: OutputTimes,
) {
	private val submitted = ArrayDeque<Long>()
	private var lastOutputUs: Long? = null
	private var holdSinceMs: Long? = null
	private var expired = false
	private var sampledUs = -1L
	private var overdueSinceMs: Long? = null

	// Buffering stops audio as well as video. An overloaded ASS track
	// must not repeatedly restart AudioTrack on every late picture.
	private var holds = 0
	private var onTime = 0

	private companion object {
		const val MAX_HOLDS = 2
		const val MAX_PENDING = 32
		const val MAX_HOLD_MS = 5500L
		const val RECOVERY_LEAD_US = 16_000L
		const val RECOVERY_FRAMES = 12

		// Media3 can still release a late frame immediately. Allow its
		// 100 ms forced-release interval before stopping the audio clock.
		const val STALL_MS = 100L
	}

	fun reset() {
		submitted.clear()
		holds = 0
		onTime = 0
		lastOutputUs = null
		sampledUs = -1L
		overdueSinceMs = null
		holdSinceMs = null
		expired = false
	}

	fun describe(): String =
		"lastOutput=$lastOutputUs submitted=${submitted.size} from ${submitted.firstOrNull()} to ${submitted.lastOrNull()}"

	fun submit(ptsUs: Long) {
		val last = submitted.lastOrNull() ?: lastOutputUs
		if (last == ptsUs) return
		val rewind = last != null && ptsUs < last
		if (rewind || submitted.size >= MAX_PENDING) reset()
		submitted.addLast(ptsUs)
	}

	fun position(
		ptsUs: Long,
		playing: Boolean,
		speed: Float,
	) {
		sampledUs = if (playing && speed == 1f) ptsUs else -1L
		if (sampledUs < 0L) {
			onTime = 0
			overdueSinceMs = null
		}
	}

	// Only the exact submitted head can finish a live graph hold.
	// Report that edge once, before the next readiness poll clears it.
	fun available(ptsUs: Long): Boolean {
		if (ptsUs == lastOutputUs) return false
		if (lastOutputUs?.let { ptsUs < it } == true) reset()
		val completedHold = holdSinceMs != null && submitted.firstOrNull() == ptsUs
		recordRecovery(leadUs(ptsUs))
		overdueSinceMs = null
		while (submitted.isNotEmpty() && submitted.first() <= ptsUs) submitted.removeAt(0)
		lastOutputUs = ptsUs
		holdSinceMs = null
		expired = false
		return completedHold
	}

	private fun leadUs(ptsUs: Long): Long {
		val submittedHead = submitted.firstOrNull() == ptsUs && sampledUs >= 0L
		val adjacent = submittedHead && FilmCadence.adjacent(lastOutputUs, ptsUs)
		return if (adjacent) ptsUs - sampledUs else 0L
	}

	// Only consecutive timely outputs prove recovery, not paused callbacks.
	private fun recordRecovery(leadUs: Long) {
		val timely = leadUs >= RECOVERY_LEAD_US && holdSinceMs == null
		onTime = if (timely) minOf(onTime + 1, RECOVERY_FRAMES) else 0
		if (onTime == RECOVERY_FRAMES) holds = 0
	}

	private val holdingOrExpired: Boolean get() = holdSinceMs != null || expired

	private fun adjacentHead(): Long? = submitted.firstOrNull()?.takeIf { FilmCadence.adjacent(lastOutputUs, it) }

	// At a seek the first picture is already processed. Let the clock run
	// while GL finishes its exact submitted successor, only if that picture
	// falls within one long film slot of the requested position.
	fun canStartSeek(
		positionUs: Long,
		speed: Float,
	): Boolean {
		val validClock = positionUs >= 0L && speed == 1f
		if (!validClock || holdingOrExpired) return false
		val next = adjacentHead() ?: return false
		return requireNotNull(lastOutputUs) >= positionUs && next - positionUs <= FilmCadence.LONG_SLOT_US
	}

	// Visit the media deadline once. While confirming a stall keep normal
	// decoder scheduling. A completed graph frame already wakes the player.
	fun nextCheckUs(
		positionUs: Long,
		speed: Float,
		normalUs: Long,
	): Long {
		val next = adjacentHead() ?: return normalUs
		val validClock = positionUs >= 0L && speed == 1f
		val active = validClock && positionUs >= requireNotNull(lastOutputUs)
		val confirming = holdingOrExpired || overdueSinceMs != null
		val poll = active && !confirming && holds < MAX_HOLDS
		val unit = FilmCadence.US_PER_MS
		if (!poll || normalUs <= unit) return normalUs
		val remaining = maxOf(unit, next - positionUs)
		return minOf(normalUs, (remaining + unit - 1L) / unit * unit)
	}

	fun waiting(
		positionUs: Long,
		playing: Boolean,
		speed: Float,
		nowMs: Long,
	): Boolean {
		val previous = lastOutputUs ?: return false
		val next = submitted.firstOrNull() ?: return false
		val active = speed == 1f && positionUs >= previous
		return if (active && FilmCadence.adjacent(previous, next)) {
			checkHold(next, positionUs, playing, nowMs)
		} else {
			holdSinceMs = null
			overdueSinceMs = null
			false
		}
	}

	private fun checkHold(
		next: Long,
		positionUs: Long,
		playing: Boolean,
		nowMs: Long,
	): Boolean {
		// The paused picture needs a running clock to leave the sink.
		if (queue.awaitingDecision) {
			overdueSinceMs = null
			return false
		}
		// Stop once per stalled picture. While buffering, STATE_ENABLED
		// replaces STATE_STARTED, but the same graph keeps processing.
		val start = holdSinceMs
		if (start != null) {
			if (nowMs - start in 0L until MAX_HOLD_MS) return true
			expired = true
			holdSinceMs = null
		}
		val overdue = playing && positionUs >= next
		val eligible = !expired && holds < MAX_HOLDS
		return if (overdue && eligible) {
			confirmStall(positionUs - next, nowMs)
		} else {
			overdueSinceMs = null
			false
		}
	}

	// A single late callback cannot prove sustained starvation.
	private fun confirmStall(
		delayUs: Long,
		nowMs: Long,
	): Boolean {
		val since = overdueSinceMs
		if (since == null || nowMs < since) {
			overdueSinceMs = nowMs
			return false
		}
		if (nowMs - since < STALL_MS || delayUs < STALL_MS * FilmCadence.US_PER_MS) return false
		overdueSinceMs = null
		holds++
		onTime = 0
		holdSinceMs = nowMs
		return true
	}
}
