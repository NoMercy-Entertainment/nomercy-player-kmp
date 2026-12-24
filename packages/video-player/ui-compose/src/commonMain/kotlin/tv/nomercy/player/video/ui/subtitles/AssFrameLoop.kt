// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.subtitles

import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import tv.nomercy.player.video.subtitles.AssRenderer
import kotlin.coroutines.CoroutineContext

// Renders once per announced frame, for that frame's own time, and shows the
// picture at that frame's release. With no announcement (a paused video, the
// seek gap) it holds the last frame's time, so nothing is rendered for a guess.
internal suspend fun AssRenderer.rasteriseOnFrames(
	drawing: AssDrawing,
	surface: IntSize,
	feed: AssFeed,
	onFrame: (AssOverlay) -> Unit,
) {
	val frames: AssFrameSource = feed.frames ?: return
	val geometry = Geometry()
	var held: Long? = null
	val watch = ItemWatch(feed.itemKey)

	withContext(Dispatchers.Default) {
		val rendered = pictureQueue(feed, frames, onFrame)
		val reader = FrameReader(this, frames)
		while (coroutineContext.isActive) {
			val tick = reader.poll()
			held = tick?.timeMs ?: held

			syncGeometry(drawing, surface, feed.stretching, geometry)

			val clear: Boolean = watch.changed()
			held = held.takeUnless { clear }

			val timeMs: Long = held ?: feed.positionMs()
			val drawn: DrawnPicture = draw(drawing, geometry, timeMs, clear = clear) ?: continue
			val picture = RenderedPicture(tick, drawn)
			if (rendered != null) {
				rendered.send(picture)
			} else {
				val latest = prepareForDisplay(drawing, geometry, frames, picture)
				if (latest !== picture) held = latest.tick?.timeMs
				latest.drawn.show(onFrame)
				feed.awaitPainted?.invoke()
			}
		}
	}
}

// libass reports a change once. A stopped loop still finishes the picture it is on
// and leaves it for the next loop; it never starts another one.
private suspend fun AssRenderer.draw(
	drawing: AssDrawing,
	geometry: Geometry,
	timeMs: Long,
	clear: Boolean = false,
	replacePending: Boolean = false,
): DrawnPicture? {
	val loop: CoroutineContext = currentCoroutineContext()
	val drawn: DrawnPicture? =
		withContext(NonCancellable + Dispatchers.Default) {
			drawing.turn.withLock {
				val overlay: AssOverlay? =
					if (loop.isActive) {
						nextPicture(this@draw, drawing, timeMs, geometry.target, geometry.repaint, clear, replacePending)
					} else {
						null
					}
				overlay?.let { DrawnPicture(this@draw, it) }?.also { drawing.newest = it }
			}
		}
	geometry.repaint = repaintAfter(geometry.repaint, clear, drawn)
	return drawn
}

// Keep a single in-flight read across idle polls. Canceling next() at that
// boundary could discard a frame already removed from the decoder queue.
private class FrameReader(
	private val scope: CoroutineScope,
	private val frames: AssFrameSource,
) {
	private var pending: Deferred<AssFrameTick>? = null

	suspend fun poll(): AssFrameTick? {
		val read = pending ?: scope.async(start = CoroutineStart.UNDISPATCHED) { frames.next() }
		val tick = withTimeoutOrNull(IDLE_POLL_MS) { read.await() }
		pending = if (tick == null) read else null
		return tick
	}
}

// A picture and the frame it was rendered for; no tick means show it at once.
private class RenderedPicture(
	val tick: AssFrameTick?,
	val drawn: DrawnPicture,
)

private suspend fun AssRenderer.prepareForDisplay(
	drawing: AssDrawing,
	geometry: Geometry,
	frames: AssFrameSource,
	picture: RenderedPicture,
): RenderedPicture {
	// The outstanding next() owns the queue during an idle refresh.
	val tick = picture.tick ?: return picture
	frames.awaitRelease(tick)
	if (frames !is AssFrameCatchUp) return picture
	var latest = picture
	var pendingBitmap = picture.drawn.overlay.bitmap != null
	var remaining = MAX_REPLACEMENTS
	while (remaining > 0) {
		remaining--
		val due = frames.pollDue() ?: break
		val replacement = draw(drawing, geometry, due.timeMs, replacePending = pendingBitmap)
		// An unchanged cue refers to the unpublished render, not the older
		// bitmap on screen. An intervening clear does not free the front slot.
		pendingBitmap = pendingBitmap || replacement?.overlay?.bitmap != null
		latest = RenderedPicture(due, replacement ?: latest.drawn)
		frames.awaitRelease(due)
	}
	return latest
}

// A separate consumer lets the renderer prepare the next picture while a
// previous one awaits release. Android reuses two mutable bitmaps and needs
// the producer to wait for Compose to paint before using either slot again.
private fun CoroutineScope.pictureQueue(
	feed: AssFeed,
	frames: AssFrameSource,
	onFrame: (AssOverlay) -> Unit,
): Channel<RenderedPicture>? {
	if (feed.awaitPainted != null) return null
	val queue = Channel<RenderedPicture>(RENDERED_DEPTH)
	launch {
		for (picture in queue) {
			picture.tick?.let { frames.awaitRelease(it) }
			picture.drawn.show(onFrame)
		}
	}
	return queue
}

// A slow sign can miss its deadline and the replacement can itself cross
// a cut. Allow a second check for that cut, but bound the work so a decoder
// that is permanently faster than the renderer cannot starve the display.
private const val MAX_REPLACEMENTS = 2

// Recheck the surface and track while a paused decoder is silent.
private const val IDLE_POLL_MS = 100L

// Rendered pictures waiting for their release; about a second of frames at 24 fps.
private const val RENDERED_DEPTH = 32
