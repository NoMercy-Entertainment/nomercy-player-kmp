// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.subtitles

import androidx.compose.ui.unit.IntSize
import tv.nomercy.player.video.Stretching
import tv.nomercy.player.video.subtitles.AssSize
import kotlin.math.roundToInt

// The pane decides how many pixels are drawn, except at native size. PlayRes is a
// coordinate space, not a resolution: drawing at it and scaling up came out soft.
internal fun rasterSize(
	source: AssSize?,
	surface: IntSize,
	stretching: Stretching = Stretching.Uniform,
): IntSize {
	val space: AssSize = source?.takeIf { it.width > 0 && it.height > 0 } ?: return surface

	// The subtitle box is the painted picture clipped to the pane. Crop and
	// stretch paint past or across the pane; native size is clipped when larger.
	return when {
		// Not measured yet, so the track's own space is the only size known.
		surface.width <= 0 || surface.height <= 0 -> IntSize(space.width, space.height)
		stretching == Stretching.Fill || stretching == Stretching.ExactFit -> surface
		stretching == Stretching.None -> nativeBox(space, surface)
		else -> fittedBox(space, surface)
	}
}

// How large the whole picture is while Crop cuts off its edges. Zero in every other mode.
internal fun croppedPicture(
	source: AssSize?,
	surface: IntSize,
	stretching: Stretching,
): IntSize {
	val space: AssSize? = source?.takeIf { it.width > 0 && it.height > 0 }
	if (space == null || stretching != Stretching.ExactFit) return IntSize.Zero
	val zoom: Double =
		maxOf(
			surface.width.toDouble() / space.width.toDouble(),
			surface.height.toDouble() / space.height.toDouble(),
		)
	return IntSize((space.width * zoom).roundToInt(), (space.height * zoom).roundToInt())
}

private fun nativeBox(
	space: AssSize,
	surface: IntSize,
): IntSize {
	val inside: Boolean = space.width <= surface.width && space.height <= surface.height
	return if (inside) IntSize(space.width, space.height) else surface
}

// The video's box in screen pixels, so cues stay on the picture and out of the
// letterbox. No cap: the pane bounds it, and a 4K panel should get its pixels.
private fun fittedBox(
	space: AssSize,
	surface: IntSize,
): IntSize {
	val scale: Double =
		minOf(
			surface.width.toDouble() / space.width.toDouble(),
			surface.height.toDouble() / space.height.toDouble(),
		)
	return IntSize(
		(space.width * scale).toInt().coerceAtLeast(1),
		(space.height * scale).toInt().coerceAtLeast(1),
	)
}
