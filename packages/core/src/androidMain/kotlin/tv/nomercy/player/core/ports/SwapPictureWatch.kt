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
				delay(TIMEOUT_MS)
				if (canShow()) restart()
			}
	}

	fun settle() {
		pending?.cancel()
		pending = null
	}

	companion object {
		// A normal load on a slow TV box needs 1.9 s to its first picture.
		const val TIMEOUT_MS = 2_000L
	}
}
