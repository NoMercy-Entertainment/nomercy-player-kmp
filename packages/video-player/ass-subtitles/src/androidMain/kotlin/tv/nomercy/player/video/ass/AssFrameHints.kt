// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ass

// The decoder can submit an entire 12-frame animation before GL catches up.
// Queue only timestamps, never additional rendered images.
private const val MAX_HINTS = 32
private const val MICROS_PER_MILLI = 1000L

// The playback thread only queues timestamps. At most one CPU image may be
// prepared ahead of GL. Never let a backlog retain bitmaps or masks.
internal class AssFrameHints(
	private val requestWork: () -> Unit,
) {
	private val times = ArrayDeque<Long>()
	private var queued = false
	private var attempted = false
	private var targetUs: Long? = null
	private var lastOfferedUs: Long? = null
	private var presentedUs: Long? = null

	@Synchronized
	fun waiting(): Boolean = lastOfferedUs != null

	@Synchronized
	fun offer(us: Long) {
		// MediaCodec submits in display order. A backward seek starts a new
		// sequence even when the previous decoder queue was full.
		val previous = lastOfferedUs
		if (previous == us) return
		if (previous != null && us < previous) clear()
		lastOfferedUs = us
		if (times.size >= MAX_HINTS) return
		times.addLast(us)
		schedule()
	}

	@Synchronized
	fun clear() {
		times.clear()
		attempted = false
		targetUs = null
		lastOfferedUs = null
		presentedUs = null
	}

	@Synchronized
	fun retry() {
		attempted = false
		schedule()
	}

	@Synchronized
	fun take(leadUs: Long): Long? {
		queued = false
		if (leadUs > 0L) skipPassed(leadUs)
		// After a burst fills the queue, GL still supplies real timestamps for the dropped hints.
		targetUs = times.firstOrNull() ?: presentedUs.takeIf { waiting() && it != targetUs }
		attempted = targetUs != null
		return targetUs
	}

	// A slow draw skips the pictures that pass the screen before it is done.
	private fun skipPassed(leadUs: Long) {
		// The screen may already have advanced during the previous draw.
		val readyUs = (targetUs ?: return) + leadUs
		while (times.size > 1 && times.first() < readyUs) times.removeFirst()
	}

	// A missed hint (first frame, format switch, full queue) must never discard
	// later PTS values already submitted by the codec. If GL is still behind the
	// first hint, do not prepare it again after every earlier frame.
	@Synchronized
	fun consume(drawnUs: Long) {
		presentedUs = drawnUs
		if (lastOfferedUs?.let { isDrawn(it, drawnUs) } == true) lastOfferedUs = null
		if (times.isEmpty()) attempted = false
		while (times.isNotEmpty() && isDrawn(times.first(), drawnUs)) {
			times.removeFirst()
			attempted = false
		}
		schedule()
	}

	private fun isDrawn(
		hintUs: Long,
		drawnUs: Long,
	): Boolean = hintUs <= drawnUs || drawnUs >= 0L && hintUs / MICROS_PER_MILLI == drawnUs / MICROS_PER_MILLI

	private fun schedule() {
		val alreadyAsked = queued || attempted
		if (alreadyAsked || !waiting()) return
		queued = true
		requestWork()
	}
}
