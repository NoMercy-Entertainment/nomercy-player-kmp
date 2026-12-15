// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import kotlin.math.round

private const val MILLIS_PER_SECOND = 1_000.0

// A whole millisecond converted to seconds and back can fall just short of
// the original boundary (8.03 s becomes 8029.999... ms). Restore it only if
// the nearest millisecond represents exactly the input time in seconds.
internal fun playbackMillis(seconds: Double): Long {
	val scaled = seconds * MILLIS_PER_SECOND
	val nearest = round(scaled)
	return if (nearest / MILLIS_PER_SECOND == seconds) nearest.toLong() else scaled.toLong()
}
