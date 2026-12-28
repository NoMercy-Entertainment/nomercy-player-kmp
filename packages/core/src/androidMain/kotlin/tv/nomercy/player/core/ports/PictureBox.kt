// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import android.content.Context
import android.hardware.display.DisplayManager
import android.util.DisplayMetrics
import android.view.Display
import kotlin.math.roundToInt

private val VideoSize.shorterSide: Int get() = minOf(width, height)

internal fun displayModeOf(context: Context): Display.Mode? =
	context
		.getSystemService(DisplayManager::class.java)
		?.getDisplay(Display.DEFAULT_DISPLAY)
		?.mode

/** The box of [view] on the default display. Before there is a view the whole screen counts. */
internal fun pictureBoxOf(
	context: Context,
	view: VideoSize?,
): VideoSize {
	val metrics: DisplayMetrics = context.resources.displayMetrics
	val ui = VideoSize(metrics.widthPixels, metrics.heightPixels)
	val panel: VideoSize? = displayModeOf(context)?.let { mode -> VideoSize(mode.physicalWidth, mode.physicalHeight) }
	return pictureBox(view, ui, panel ?: ui)
}

/** A 4K television draws its UI at 1080p, so a view is counted in the pixels of the panel. */
internal fun pictureBox(
	view: VideoSize?,
	ui: VideoSize,
	panel: VideoSize,
): VideoSize {
	val box: VideoSize = view ?: ui
	if (ui.shorterSide <= 0 || box.shorterSide <= 0) return panel
	val scale: Double = (panel.shorterSide.toDouble() / ui.shorterSide).coerceAtLeast(1.0)
	// System bars make the UI smaller than the panel, and then a full view would come out too large.
	val fitted: Double = minOf(scale, (panel.shorterSide.toDouble() / box.shorterSide).coerceAtLeast(1.0))
	return VideoSize((box.width * fitted).roundToInt(), (box.height * fitted).roundToInt())
}
