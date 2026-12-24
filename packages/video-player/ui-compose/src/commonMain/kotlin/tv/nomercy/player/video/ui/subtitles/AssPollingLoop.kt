// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.subtitles

import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import tv.nomercy.player.video.subtitles.AssRenderer
import kotlin.coroutines.coroutineContext
import kotlin.time.TimeSource

// Renders for the player's position once per display frame, for an engine that
// announces no frames.
internal suspend fun AssRenderer.rasterise(
	drawing: AssDrawing,
	surface: IntSize,
	feed: AssFeed,
	onFrame: (AssOverlay) -> Unit,
) {
	var frameClock: TimeSource.Monotonic.ValueTimeMark = TimeSource.Monotonic.markNow()
	val geometry = Geometry()
	val watch = ItemWatch(feed.itemKey)

	while (coroutineContext.isActive) {
		syncGeometry(drawing, surface, feed.stretching, geometry)

		// Read on the composition thread: an engine's own position is main-thread-only.
		// Handed to libass as is: the host gives the time of the frame on screen.
		val now: Long = feed.positionMs()

		// Drawn off the composition thread, or every poll blocks the frame it draws into.
		// NonCancellable with the publish inside: libass reports a change once, so a
		// frame dropped by a restart would leave the old cue on screen.
		val clear: Boolean = watch.changed()
		val drawn: AssOverlay? =
			withContext(NonCancellable + Dispatchers.Default) {
				drawing.turn.withLock {
					nextPicture(this@rasterise, drawing, now, geometry.target, geometry.repaint, clear)?.also(onFrame)
				}
			}
		geometry.repaint = repaintAfter(geometry.repaint, clear, drawn)

		// withFrameNanos paces this at display rate, but a window that is not presenting
		// does not throttle it: measured at 500-600 turns a second. So it has its own floor.
		val elapsed: Long = frameClock.elapsedNow().inWholeMilliseconds
		if (elapsed < FRAME_FLOOR_MS) delay(FRAME_FLOOR_MS - elapsed)
		frameClock = TimeSource.Monotonic.markNow()

		withFrameNanos { it }
	}
}

// One frame at 60 Hz: smooth for a moving cue, and more than a karaoke wipe needs.
private const val FRAME_FLOOR_MS = 16L
