// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.subtitles

// Holds a finished caption picture until its frame's release minus the display lead; a late one goes at once.
internal class ReleaseGate(
	private val nowNs: () -> Long,
	private val sleepMs: suspend (Long) -> Unit,
	private val leadNs: Long = DISPLAY_LEAD_NS,
) {
	suspend fun await(releaseNs: Long) {
		val waitMs = (releaseNs - leadNs - nowNs()) / NANOS_PER_MILLI
		if (waitMs > 0) sleepMs(waitMs)
	}
}
