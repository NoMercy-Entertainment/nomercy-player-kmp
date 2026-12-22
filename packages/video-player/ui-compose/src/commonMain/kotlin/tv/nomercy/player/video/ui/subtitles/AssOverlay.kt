// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.subtitles

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.flow.MutableStateFlow
import tv.nomercy.player.video.Stretching
import tv.nomercy.player.video.subtitles.AssImage
import kotlin.math.roundToInt

internal class PublishedOverlay(
	val serial: Int,
	val overlay: AssOverlay,
)

@Composable
internal fun AssDrawing.DisplayOverlay(
	frame: () -> PublishedOverlay?,
	painted: MutableStateFlow<Int>,
	stretching: Stretching,
	description: String?,
) {
	if (picture.reusesBitmaps) {
		ReusableOverlay(description, stretching, frame, painted)
	} else {
		// Desktop Skia needs the serial of the exact bitmap captured by
		// composition before the draw phase can safely release older images.
		val published = frame() ?: return
		val bitmap = published.overlay.bitmap ?: return
		Image(
			bitmap = bitmap,
			contentDescription = description,
			contentScale = if (stretching == Stretching.None) ContentScale.None else ContentScale.Fit,
			modifier =
				Modifier.fillMaxSize().drawWithContent {
					drawContent()
					picture.painted(published.serial)
					painted.value = published.serial
				},
		)
	}
}

// Read the overlay and its serial in the draw phase. Going through composition
// and layout for every moving sign can cost an extra display interval.
@Composable
private fun ReusableOverlay(
	description: String?,
	stretching: Stretching,
	frame: () -> PublishedOverlay?,
	painted: MutableStateFlow<Int>,
) {
	Box(
		Modifier
			.fillMaxSize()
			.semantics {
				if (description != null) contentDescription = description
			}.drawWithContent {
				drawContent()
				frame()?.let { published ->
					drawOverlay(published.overlay, stretching == Stretching.None)
					painted.value = published.serial
				}
			},
	)
}

// A missing overlay means "unchanged". An overlay with no bitmap means "clear".
internal class AssOverlay(
	val bitmap: ImageBitmap?,
	val target: IntSize,
	val origin: IntOffset = IntOffset.Zero,
)

internal fun DrawScope.drawOverlay(
	frame: AssOverlay,
	nativeSize: Boolean,
) {
	val bitmap = frame.bitmap ?: return
	val scale = if (nativeSize) 1f else minOf(size.width / frame.target.width, size.height / frame.target.height)
	val left = (size.width - frame.target.width * scale) / 2 + frame.origin.x * scale
	val top = (size.height - frame.target.height * scale) / 2 + frame.origin.y * scale
	drawImage(
		image = bitmap,
		dstOffset = IntOffset(left.roundToInt(), top.roundToInt()),
		dstSize = IntSize((bitmap.width * scale).roundToInt(), (bitmap.height * scale).roundToInt()),
	)
}

// Keep libass at video resolution. Only the CPU blend, bitmap upload and draw use
// a smaller rectangle. A moving sign usually changes its position on every frame
// but needs the same amount of storage. Grow in blocks and reuse both slots.
internal class AssViewport {
	private var surface = IntSize.Zero
	private var smallFrames = 0
	var size: IntSize = IntSize.Zero
		private set
	var origin: IntOffset = IntOffset.Zero
		private set

	fun fit(
		images: List<AssImage>,
		target: IntSize,
	): List<AssImage> {
		var left = target.width
		var top = target.height
		var right = 0
		var bottom = 0
		for (image in images) {
			if (image.width <= 0 || image.height <= 0) continue
			left = minOf(left, image.x.coerceAtLeast(0))
			top = minOf(top, image.y.coerceAtLeast(0))
			right = maxOf(right, (image.x + image.width).coerceAtMost(target.width))
			bottom = maxOf(bottom, (image.y + image.height).coerceAtMost(target.height))
		}
		if (right <= left || bottom <= top) return emptyList()
		resize(target, right - left, bottom - top)
		origin = IntOffset(minOf(left, target.width - size.width), minOf(top, target.height - size.height))
		if (origin == IntOffset.Zero) return images
		return images.map { it.copy(x = it.x - origin.x, y = it.y - origin.y) }
	}

	// End credits or a title can cover the entire screen. Reclaim that space
	// once the active area stays small, without resizing for every karaoke flash.
	private fun resize(
		target: IntSize,
		width: Int,
		height: Int,
	) {
		val required = IntSize(aligned(width, target.width), aligned(height, target.height))
		val small = required.width.toLong() * required.height <= size.width.toLong() * size.height / 2
		smallFrames = if (small) smallFrames + 1 else 0
		if (surface != target || smallFrames >= SHRINK_AFTER) {
			surface = target
			smallFrames = 0
			size = required
		} else {
			size = IntSize(maxOf(size.width, required.width), maxOf(size.height, required.height))
		}
	}

	private fun aligned(
		value: Int,
		limit: Int,
	): Int = minOf((value + BLOCK - 1) / BLOCK * BLOCK, limit)

	private companion object {
		const val BLOCK = 64
		const val SHRINK_AFTER = 4
	}
}
