// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import kotlin.math.roundToInt

/**
 * How large the picture is meant to be shown, in video pixels, pixel aspect
 * included. The web's `videoWidth` and `videoHeight`.
 */
public data class VideoSize(
	val width: Int,
	val height: Int,
) {
	public companion object {
		/** Null when the engine has no picture yet. */
		public fun of(
			width: Int,
			height: Int,
			pixelAspect: Float = 1f,
		): VideoSize? {
			val shownWidth: Int = (width * pixelAspect).roundToInt()
			return if (shownWidth > 0 && height > 0) VideoSize(shownWidth, height) else null
		}
	}
}
