// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.subtitles

import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import tv.nomercy.player.video.subtitles.AssFrame
import tv.nomercy.player.video.subtitles.AssFrameCompositor
import tv.nomercy.player.video.subtitles.AssImage
import tv.nomercy.player.video.subtitles.AssRenderer
import tv.nomercy.player.video.subtitles.AssSurfaceFrame

// Turns libass images into a bitmap. One per layer: the compositor owns the pixel
// buffers and the surface owns the toolkit's copy of them.
internal class AssDrawing(
	val compositor: AssFrameCompositor,
	val picture: AssPictureSurface,
) {
	private val viewport = AssViewport()

	// Held for one whole frame, sizing included. A resize starts a second loop while
	// the first still blends, and both would write the same buffers.
	val turn: Mutex = Mutex()

	// True while the last picture published is the empty one.
	var cleared: Boolean = false

	// The last picture a frame loop drew, for the loop that replaces it. Guarded by [turn].
	var newest: DrawnPicture? = null

	suspend fun composite(
		images: List<AssImage>,
		target: IntSize,
		replacePending: Boolean,
	): AssOverlay {
		val crop = picture.reusesBitmaps
		val runs = if (crop) viewport.fit(images, target) else images
		// A cut must not wait for a full transparent bitmap copy and GPU upload.
		if (crop && runs.isEmpty()) return AssOverlay(null, target)
		val size = if (crop) viewport.size else target
		val frame: AssSurfaceFrame = compositor.renderParallel(runs, size.width, size.height)
		val bitmap = picture.bitmap(frame, size.width, size.height, replacePending)
		return AssOverlay(bitmap, target, viewport.origin)
	}
}

// Shown at most once, by the loop that drew it or by the loop that replaced that one.
// The desktop surface counts each showing to know which bitmaps it may free.
internal class DrawnPicture(
	val renderer: AssRenderer,
	val overlay: AssOverlay,
) {
	private val shown = MutableStateFlow(false)

	fun show(onFrame: (AssOverlay) -> Unit): Boolean {
		val first: Boolean = shown.compareAndSet(expect = false, update = true)
		if (first) onFrame(overlay)
		return first
	}
}

// Null means "keep what is on screen": most frames of a still cue are unchanged.
@Suppress("ReturnCount")
internal suspend fun nextPicture(
	renderer: AssRenderer,
	drawing: AssDrawing,
	timeMs: Long,
	target: IntSize,
	repaint: Boolean = false,
	clear: Boolean = false,
	replacePending: Boolean = false,
): AssOverlay? {
	// A new item drops the old picture; "unchanged" would keep it on screen.
	if (clear) {
		drawing.cleared = false
		return blank(drawing, target)
	}
	// No frame means "nothing changed", unless the track is gone: then the last
	// picture has to leave the screen too.
	val frame: AssFrame =
		renderer.render(timeMs)
			?: return if (renderer.hasTrack()) null else blank(drawing, target)
	// A repaint draws images libass called unchanged, but never an empty list: a frame
	// skipped during a track switch is empty too, and would wipe a cue still due.
	val forced: Boolean = repaint && frame.images.isNotEmpty()
	if (!frame.changed && !forced) return null

	drawing.cleared = false
	return drawing.composite(frame.images, target, replacePending)
}

// Nothing, drawn once. Every tick without a track drew a new full-screen empty frame.
private suspend fun blank(
	drawing: AssDrawing,
	target: IntSize,
): AssOverlay? {
	if (drawing.cleared) return null
	drawing.cleared = true
	return drawing.composite(emptyList(), target, false)
}
