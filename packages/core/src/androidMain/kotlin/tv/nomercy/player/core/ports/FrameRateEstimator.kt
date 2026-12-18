// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

// The rate of a stream whose Format declares none, from frame presentation
// times. Median interval, so a seek or a dropped frame does not move it.
internal class FrameRateEstimator {
	private val times: ArrayDeque<Long> = ArrayDeque()

	fun onFrame(presentationTimeUs: Long) {
		if (times.isNotEmpty() && presentationTimeUs <= times.last()) return
		times.addLast(presentationTimeUs)
		if (times.size > WINDOW) times.removeAt(0)
	}

	fun reset() {
		times.clear()
	}

	fun rate(): Float? {
		if (times.size < MIN_FRAMES) return null
		val intervals: List<Long> = times.zipWithNext { earlier, later -> later - earlier }.sorted()
		val median: Long = intervals[intervals.size / 2]
		if (median <= 0L) return null
		return MICROS_PER_SECOND / median.toFloat()
	}

	private companion object {
		const val WINDOW: Int = 30
		const val MIN_FRAMES: Int = 8
		const val MICROS_PER_SECOND: Float = 1_000_000f
	}
}
