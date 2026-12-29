// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

/** A larger step than this between two looks is a seek, so no picture was due in it. */
private const val LARGEST_STEP_SECONDS = 2.0

/** For an engine that counts dropped frames only: the frames due follow from the rate and the time played. */
internal class PlayedPicture {
	private var playedSeconds: Double = 0.0
	private var lastSeconds: Double? = null

	fun restart() {
		playedSeconds = 0.0
		lastSeconds = null
	}

	/** Null: nobody counts, or the source does not say its rate. */
	fun frames(
		seconds: Double,
		dropped: Int?,
		framesPerSecond: Double,
	): FrameCount? {
		val step: Double = seconds - (lastSeconds ?: seconds)
		if (step > 0 && step <= LARGEST_STEP_SECONDS) playedSeconds += step
		lastSeconds = seconds
		if (dropped == null || framesPerSecond <= 0) return null
		val due: Int = (playedSeconds * framesPerSecond).toInt()
		return FrameCount(presented = null, dropped = dropped, due = due)
	}
}
