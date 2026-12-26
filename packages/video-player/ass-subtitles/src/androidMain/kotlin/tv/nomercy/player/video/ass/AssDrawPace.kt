// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ass

import android.util.Log
import java.util.concurrent.TimeUnit

// Core logs its holds under this tag, so one filter shows a hold and its cause.
private const val LOG_TAG = "nm-video-backend"

private const val NANOS_PER_MICRO = 1000L

// One 24 fps frame: a draw this fast can be made for every picture.
private const val FRAME_NANOS = 41_000_000L

// The effect holds three pictures ahead of the screen. Past that, the video itself is late.
private const val MAX_BEHIND_NANOS = 3 * FRAME_NANOS

// A larger step between two pictures is a seek, not playback that made up for lost time.
private const val MAX_STEP_US = 100_000L

/** Tells whether drawing the subtitles for every picture would hold up the video. */
internal class AssDrawPace(
	private val nanoTime: () -> Long,
) {
	@Volatile
	var late: Boolean = false
		private set

	/** How far ahead of the screen the next picture must be drawn to be ready in time. */
	@Volatile
	var leadUs: Long = 0L
		private set

	private var behindNanos = 0L
	private var lastUs: Long? = null

	/** How long GL may still wait for the worker, with one frame left to show its picture in time. */
	val patienceNanos: Long get() = (MAX_BEHIND_NANOS - FRAME_NANOS - behindNanos).coerceAtLeast(0L)

	/** GL has to go on without a draw that is unfinished or can take long. */
	fun outOfTime() {
		late = true
	}

	/** Counts a draw that the video waits for. */
	fun <T> whileVideoWaits(
		us: Long,
		draw: () -> T,
	): T {
		val start = nanoTime()
		val result = draw()
		val spent = nanoTime() - start
		val playedUs = lastUs?.let { (us - it).coerceIn(0L, MAX_STEP_US) } ?: 0L
		lastUs = us
		behindNanos = (behindNanos + spent - playedUs * NANOS_PER_MICRO).coerceAtLeast(0L)
		if (behindNanos > MAX_BEHIND_NANOS) late = true
		if (spent > MAX_BEHIND_NANOS) {
			Log.i(LOG_TAG, "the picture at ${us}us waited ${TimeUnit.NANOSECONDS.toMillis(spent)}ms for its subtitles")
		}
		return result
	}

	/** Counts a draw on the worker. One that fits in a frame ends the late state. */
	fun <T> onWorker(draw: () -> T): T {
		val start = nanoTime()
		val result = draw()
		val spent = nanoTime() - start
		if (spent <= FRAME_NANOS) {
			late = false
			behindNanos = 0L
		}
		leadUs = if (late) spent / NANOS_PER_MICRO else 0L
		return result
	}
}
