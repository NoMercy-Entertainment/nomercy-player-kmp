// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ass

/** Tells whether a track or its fonts are still being replaced. Loads overlap on one dispatcher. */
internal class TrackChanges {
	@kotlin.concurrent.Volatile
	private var running = 0

	val ongoing: Boolean get() = running > 0

	inline fun <T> during(change: () -> T): T {
		running++
		try {
			return change()
		} finally {
			running--
		}
	}
}
