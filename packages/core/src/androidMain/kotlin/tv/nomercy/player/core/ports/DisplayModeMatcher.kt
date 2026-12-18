// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import kotlin.math.abs
import kotlin.math.roundToInt

// The id is carried only to hand the mode back to its own window. Two modes are
// the same when width, height and refresh rate agree: the id lists of
// Display.Mode and the display info differ on one panel.
internal data class PanelMode(
	val width: Int,
	val height: Int,
	val refreshRate: Float,
	val id: Int = 0,
)

// Picks the mode a film should be shown in: its own rate, or a whole multiple.
// Resolution never drops, because the track selector sizes the ladder from the
// active mode.
internal object DisplayModeMatcher {
	// 23.976 against 23.976025 is the same rate.
	private const val TOLERANCE_HZ: Float = 0.01f

	private const val MAX_MULTIPLE: Int = 3

	fun pick(
		contentFps: Float,
		current: PanelMode,
		supported: List<PanelMode>,
	): PanelMode? {
		if (contentFps.isNaN() || contentFps <= 0f) return null
		val sameSize: List<PanelMode> =
			supported.filter { it.width == current.width && it.height == current.height }

		sameSize.firstOrNull { abs(it.refreshRate - contentFps) <= TOLERANCE_HZ }?.let { return it }

		return sameSize
			.mapNotNull { mode -> multipleOf(contentFps, mode)?.let { multiple -> multiple to mode } }
			.minByOrNull { it.first }
			?.second
	}

	private fun multipleOf(
		contentFps: Float,
		mode: PanelMode,
	): Int? {
		val multiple: Int = (mode.refreshRate / contentFps).roundToInt()
		if (multiple !in 2..MAX_MULTIPLE) return null
		return multiple.takeIf { abs(mode.refreshRate - contentFps * multiple) <= TOLERANCE_HZ * multiple }
	}
}
