// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Gives a prepared source up only when the stall it causes lasts. */
internal class StandbyStallWatch(
	private val scope: CoroutineScope,
	private val giveUp: () -> Unit,
) {
	private var pending: Job? = null

	fun stalled() {
		if (pending?.isActive == true) return
		pending =
			scope.launch {
				delay(PATIENCE_MS)
				giveUp()
			}
	}

	fun settle() {
		pending?.cancel()
		pending = null
	}

	companion object {
		// Starting a second decoder on a busy TV box holds the picture for a moment.
		const val PATIENCE_MS = 1_000L
	}
}
