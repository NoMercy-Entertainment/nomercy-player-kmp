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

/** Recovers once when the picture stays stuck. A short wait starts the count again. */
internal class StuckPictureWatch(
	private val scope: CoroutineScope,
	private val isStuck: () -> Boolean,
	private val recover: () -> Unit,
) {
	private var pending: Job? = null

	fun start() {
		settle()
		pending =
			scope.launch {
				if (staysStuck()) recover()
			}
	}

	private suspend fun staysStuck(): Boolean {
		var stuckMs = 0L
		var watchedMs = 0L
		while (stuckMs < TIMEOUT_MS && watchedMs < GIVE_UP_MS) {
			delay(STEP_MS)
			watchedMs += STEP_MS
			stuckMs = if (isStuck()) stuckMs + STEP_MS else 0L
		}
		return stuckMs >= TIMEOUT_MS
	}

	fun settle() {
		pending?.cancel()
		pending = null
	}

	companion object {
		// A normal load on a slow TV box needs 1.9 s to its first picture.
		const val TIMEOUT_MS = 2_000L

		// Audio only, or no view: nothing will ever be drawn.
		const val GIVE_UP_MS = 30_000L

		private const val STEP_MS = 250L
	}
}
