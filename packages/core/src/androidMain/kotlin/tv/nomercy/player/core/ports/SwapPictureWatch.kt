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

/** A swapped-in engine that draws nothing in time gets the fresh decode a normal load does. */
internal class SwapPictureWatch(
	private val scope: CoroutineScope,
	private val canShow: () -> Boolean,
	private val restart: () -> Unit,
) {
	private var pending: Job? = null

	fun swapped() {
		settle()
		pending =
			scope.launch {
				if (missesPicture()) restart()
			}
	}

	// Only time with media in hand counts, so a slow network never restarts its own load.
	private suspend fun missesPicture(): Boolean {
		var showableMs = 0L
		var waitedMs = 0L
		while (showableMs < TIMEOUT_MS && waitedMs < GIVE_UP_MS) {
			delay(STEP_MS)
			waitedMs += STEP_MS
			showableMs = if (canShow()) showableMs + STEP_MS else 0L
		}
		return showableMs >= TIMEOUT_MS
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
