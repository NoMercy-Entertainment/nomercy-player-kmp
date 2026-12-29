// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import kotlin.math.abs

/** A decode error this close to where playback started again is the same picture. */
private const val SAME_PLACE_SECONDS = 1.0

/** Where a live stream starts again after a decode error. */
internal class DecodeRestart {
	private var restartedAt: Double? = null

	/** The second to start at, or null when the error stands. [past] is the first place after the failed one. */
	fun startAt(
		failedAt: Double,
		past: () -> Double?,
	): Double? {
		val isSamePlace: Boolean = restartedAt?.let { abs(failedAt - it) <= SAME_PLACE_SECONDS } == true
		val start: Double? = if (isSamePlace) past()?.takeIf { it > failedAt } else failedAt
		if (start != null) restartedAt = start

		return start
	}

	fun forget() {
		restartedAt = null
	}
}
