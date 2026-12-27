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
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import tv.nomercy.libass.AssRenderer
import tv.nomercy.libass.AssSize
import tv.nomercy.player.core.ports.VideoSize
import tv.nomercy.player.video.Stretching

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
	val videoSize: () -> VideoSize? = { null },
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

// Android's video view has no native size and fits the picture, so the cues do too.
internal fun Stretching.forCues(): Stretching = if (this == Stretching.None) Stretching.Uniform else this

internal fun VideoSize.toAssSize(): AssSize = AssSize(width, height)

// The borders and blur of a script are scaled by the video's own size. Zero hands
// that back to the script, so it is only said after a size was set.
internal suspend fun AssRenderer.followVideoSize(
	drawing: AssDrawing,
	sizes: Flow<VideoSize?>,
) {
	sizes.dropWhile { it == null }.collect { size ->
		withContext(NonCancellable + Dispatchers.Default) {
			drawing.turn.withLock { storageSize(size?.width ?: 0, size?.height ?: 0) }
		}
	}
}

// Both loops size the surface, then leave the script's Fontsize, inline overrides
// and transforms to libass. Only the app sets a font scale, on the renderer itself.
internal suspend fun AssRenderer.syncGeometry(
	drawing: AssDrawing,
	surface: IntSize,
	feed: AssFeed,
	geometry: Geometry,
) {
	val space: AssSize? = feed.videoSize()?.toAssSize() ?: storageSize()
	val next: IntSize = rasterSize(space, surface, feed.stretching.forCues())
	val picture: IntSize = croppedPicture(space, surface, feed.stretching)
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
