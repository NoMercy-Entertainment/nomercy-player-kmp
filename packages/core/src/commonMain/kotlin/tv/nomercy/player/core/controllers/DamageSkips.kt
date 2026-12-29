// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import tv.nomercy.player.core.player.RecoveryLimits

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
