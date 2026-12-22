// Copyright (c) NoMercy Entertainment. SPDX-License-Identifier: Apache-2.0
package tv.nomercy.player.core.ports

/**
 * Media3's playback looper owns both callbacks. A decoder submission alone
 * does not mean the graph produced a picture. Only hold the player when an
 * actual adjacent film picture is outstanding and overdue. Never block GL.
 */
internal class FilmOutputWatch(private val queue: OutputTimes) {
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

	fun submit(ptsUs: Long) {
		val last = submitted.lastOrNull() ?: lastOutputUs
		if (last == ptsUs) return
		if ((last != null && ptsUs < last) || submitted.size >= 32) reset()
		submitted.addLast(ptsUs)
	}

	fun position(ptsUs: Long, playing: Boolean, speed: Float) {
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
		val prior = lastOutputUs
		val adjacent = prior != null && ptsUs - prior in 41_500L..42_000L &&
			sampledUs >= 0L && submitted.firstOrNull() == ptsUs
		val lead = if (adjacent) ptsUs - sampledUs else 0L
		overdueSinceMs = null
		// Re-arm only after half a second of consecutive, timely outputs.
		// Paused callbacks and a single fast frame cannot prove recovery.
		onTime = if (lead >= 16_000L && holdSinceMs == null) minOf(onTime + 1, RECOVERY_FRAMES) else 0
		if (onTime == RECOVERY_FRAMES) holds = 0
		while (submitted.isNotEmpty() && submitted.first() <= ptsUs) submitted.removeFirst()
		lastOutputUs = ptsUs
		holdSinceMs = null
		expired = false
		return completedHold
	}

	// At a seek the first picture is already processed. Let the clock run
	// while GL finishes its exact submitted successor, only if that picture
	// falls within one long film slot of the requested position.
	fun canStartSeek(positionUs: Long, speed: Float): Boolean {
		if (positionUs < 0L || speed != 1f || holdSinceMs != null || expired) return false
		val first = lastOutputUs ?: return false
		val next = submitted.firstOrNull() ?: return false
		return first >= positionUs && next - first in 41_500L..42_000L && next - positionUs <= 50_000L
	}

	// Visit the media deadline once. While confirming a stall keep normal
	// decoder scheduling. A completed graph frame already wakes the player.
	fun nextCheckUs(positionUs: Long, speed: Float, normalUs: Long): Long {
		if (normalUs <= 1_000L || speed != 1f || positionUs < 0L || expired ||
			holdSinceMs != null || overdueSinceMs != null || holds >= MAX_HOLDS) return normalUs
		val previous = lastOutputUs ?: return normalUs
		val next = submitted.firstOrNull() ?: return normalUs
		if (positionUs < previous || next - previous !in 41_500L..42_000L) return normalUs
		val remaining = next - positionUs
		if (remaining <= 1_000L) return 1_000L
		return minOf(normalUs, (remaining + 999L) / 1_000L * 1_000L)
	}

	fun waiting(positionUs: Long, playing: Boolean, speed: Float, nowMs: Long): Boolean {
		val previous = lastOutputUs ?: return false
		val next = submitted.firstOrNull() ?: return false
		if (speed != 1f || positionUs < previous || next - previous !in 41_500L..42_000L) {
			holdSinceMs = null
			overdueSinceMs = null
			return false
		}
		// On the first started pass, Media3 may need the clock to move
		// before it releases the paused picture. Stopping here would
		// keep its slot occupied and block the very output we wait for.
		// Leave nextCheckUs active so an overdue decision gets a prompt retry.
		if (queue.awaitingDecision) {
			overdueSinceMs = null
			return false
		}
		// Stop once per stalled picture. While buffering, STATE_ENABLED
		// replaces STATE_STARTED, but the same graph keeps processing.
		val start = holdSinceMs
		if (start != null) {
			if (nowMs - start in 0L until 5500L) return true
			expired = true
			holdSinceMs = null
		}
		// A single late callback (or one delayed readiness poll) is not
		// evidence of sustained starvation. In v64 a speculative hold
		// stopped AudioTrack even while the next picture was still early.
		if (!playing || expired || holds >= MAX_HOLDS || positionUs < next) {
			overdueSinceMs = null
			return false
		}
		val since = overdueSinceMs
		if (since == null || nowMs < since) {
			overdueSinceMs = nowMs
			return false
		}
		if (nowMs - since < STALL_MS || positionUs - next < STALL_MS * 1000) return false
		overdueSinceMs = null
		holds++
		onTime = 0
		holdSinceMs = nowMs
		return true
	}
}
