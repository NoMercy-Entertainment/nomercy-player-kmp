// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.subtitles

import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import tv.nomercy.player.video.Stretching
import tv.nomercy.player.video.subtitles.AssRenderer
import tv.nomercy.player.video.subtitles.AssSize

// Runs the loop that fits the feed, after showing the picture a stopped loop left behind.
internal suspend fun AssRenderer.drive(
	drawing: AssDrawing,
	surface: IntSize,
	feed: AssFeed,
	onFrame: (AssOverlay) -> Unit,
) {
	val unseen: DrawnPicture? = drawing.turn.withLock { drawing.newest?.takeIf { it.renderer === this } }
	if (unseen?.show(onFrame) == true) feed.awaitPainted?.invoke()

	if (feed.frames != null) {
		rasteriseOnFrames(drawing, surface, feed, onFrame)
	} else {
		rasterise(drawing, surface, feed, onFrame)
	}
}

internal class AssFeed(
	val positionMs: () -> Long,
	val frames: AssFrameSource?,
	val itemKey: () -> Any? = { null },
	val awaitPainted: (suspend () -> Unit)? = null,
	val stretching: Stretching = Stretching.Uniform,
)

// True once per change of the item key the loop is watching.
internal class ItemWatch(
	private val key: () -> Any?,
) {
	private var last: Any? = key()

	fun changed(): Boolean {
		val now: Any? = key()
		val moved: Boolean = now != last
		last = now
		return moved
	}
}

// A clear always repaints the next frame; otherwise a repaint stays owed until one is drawn.
internal fun repaintAfter(
	repaint: Boolean,
	clear: Boolean,
	drawn: Any?,
): Boolean = clear || (repaint && drawn == null)

internal class Geometry {
	var target: IntSize = IntSize.Zero
	var picture: IntSize = IntSize.Zero
	var repaint: Boolean = false
}

// Both loops size the surface, then leave the script's Fontsize, inline overrides
// and transforms to libass. Only the app sets a font scale, on the renderer itself.
internal suspend fun AssRenderer.syncGeometry(
	drawing: AssDrawing,
	surface: IntSize,
	stretching: Stretching,
	geometry: Geometry,
) {
	// Native size needs the video's own pixels; the script's size is not that, so it stays fitted.
	val box: Stretching = if (stretching == Stretching.None) Stretching.Uniform else stretching
	val space: AssSize? = storageSize()
	val next: IntSize = rasterSize(space, surface, box)
	val picture: IntSize = croppedPicture(space, surface, stretching)
	if (next == geometry.target && picture == geometry.picture) return
	withContext(Dispatchers.Default) {
		drawing.turn.withLock {
			pictureSize(picture.width, picture.height)
			frameSize(next.width, next.height)
		}
	}
	geometry.target = next
	geometry.picture = picture
	geometry.repaint = true
}
