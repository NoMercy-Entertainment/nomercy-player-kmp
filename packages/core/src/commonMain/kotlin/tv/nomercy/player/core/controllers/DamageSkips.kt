// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import tv.nomercy.player.core.player.RecoveryLimits
import kotlin.math.abs

/** A decoder that keeps failing where the reload started is not repaired by the next one. */
internal class SamePlaceReloads {
	private var itemId: String? = null
	private var expectedLoads = 0
	private var reloads = 0
	private var lastPlace = 0.0

	/** False: this stretch had its reloads. [loads] is the load count now, so a load of the viewer shows. */
	fun allows(
		item: String,
		at: Double,
		loads: Int,
		limits: RecoveryLimits,
	): Boolean {
		val isOwnLoad: Boolean = item == itemId && loads == expectedLoads
		val isNear: Boolean = abs(at - lastPlace) <= limits.damagedSkipSeconds * limits.damagedSkipsInARow
		if (!isOwnLoad || !isNear) reloads = 0
		if (reloads >= limits.damagedSkipsInARow) return false

		itemId = item
		lastPlace = at
		expectedLoads = loads + 1
		reloads += 1
		return true
	}
}

/** Where a damaged plain file goes on. Each new damage in the same stretch jumps further. Web's rule. */
internal class DamageSkips {
	private var itemId: String? = null
	private var skips = 0
	private var lastPlace = 0.0

	/** The place to go on at, after damage at [at]. Null: no jump is left. */
	fun next(
		item: String,
		at: Double,
		duration: Double,
		limits: RecoveryLimits,
	): Double? {
		if (item != itemId || at - lastPlace > limits.damagedSkipSeconds * limits.damagedSkipsInARow) skips = 0
		itemId = item
		val isPastEnd: Boolean = at + limits.damagedSkipSeconds * (skips + 1) >= duration
		if (isPastEnd || skips >= limits.damagedSkipsInARow) return null

		skips += 1
		lastPlace = at + limits.damagedSkipSeconds * skips
		return lastPlace
	}
}
