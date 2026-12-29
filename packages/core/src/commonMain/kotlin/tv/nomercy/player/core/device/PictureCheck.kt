// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

/** Seconds on the clock without one frame before the file itself is looked at. */
private const val NOTHING_SHOWN_MS = 8_000L

/** Seconds of the film in one count of the frames. */
private const val FRAME_WINDOW_SECONDS = 2.0

/** Below this share of the frames the file declares, part of the picture is lost. */
private const val SHOWN_SHARE = 0.7

/** What the frame counts show that the engine raises nothing for. */
internal enum class PictureTrouble { NOTHING_SHOWN, FRAMES_MISSING }

/**
 * Compares the frames that reach the screen with the frames the file declares. A dropped frame
 * counts as one that arrived: that is stutter, which [PlaybackWatch] tells.
 */
internal class PictureCheck {
	private var empty: PlaybackSample? = null
	private var window: PlaybackSample? = null

	fun restart() {
		empty = null
		window = null
	}

	fun take(
		sample: PlaybackSample,
		framesPerSecond: Double,
	): PictureTrouble? {
		val presented: Int? = sample.frames?.presented
		if (!sample.isWatchable || presented == null) {
			restart()
			return null
		}
		return if (presented == 0) nothingShown(sample) else framesMissing(sample, framesPerSecond)
	}

	// Counted on the clock: a file that shows nothing may not move the position either.
	private fun nothingShown(sample: PlaybackSample): PictureTrouble? {
		val start: PlaybackSample = empty ?: sample.also { empty = it }
		if (sample.nowMs - start.nowMs < NOTHING_SHOWN_MS) return null
		empty = sample
		return PictureTrouble.NOTHING_SHOWN
	}

	private fun framesMissing(
		sample: PlaybackSample,
		framesPerSecond: Double,
	): PictureTrouble? {
		val start: PlaybackSample = window ?: sample.also { window = it }
		val seconds: Double = sample.seconds - start.seconds
		val arrived: Int = arrivedSince(start, sample)
		if (seconds < 0.0 || arrived < 0) window = sample
		if (seconds < FRAME_WINDOW_SECONDS || arrived < 0) return null
		window = sample
		val isMissing: Boolean = framesPerSecond > 0.0 && arrived < seconds * framesPerSecond * SHOWN_SHARE
		return PictureTrouble.FRAMES_MISSING.takeIf { isMissing }
	}

	private fun arrivedSince(
		start: PlaybackSample,
		sample: PlaybackSample,
	): Int {
		val before: FrameCount = start.frames ?: return 0
		val after: FrameCount = sample.frames ?: return 0
		return arrivedBy(after) - arrivedBy(before)
	}

	private fun arrivedBy(count: FrameCount): Int = (count.presented ?: 0) + count.dropped
}
