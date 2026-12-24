// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.subtitles

import kotlin.math.roundToLong

private const val MICROS_PER_SECOND = 1_000_000.0
private const val MICROS_PER_MILLI = 1000L

// Recover the decoder's integer microseconds before flooring to libass milliseconds.
// For example, 8.03 * 1000 can be just below 8030 in binary floating point.
internal fun subtitleTimeMillis(seconds: Double): Long =
	(seconds * MICROS_PER_SECOND).roundToLong() / MICROS_PER_MILLI
