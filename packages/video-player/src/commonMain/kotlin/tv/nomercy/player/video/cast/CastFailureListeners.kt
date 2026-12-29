// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.cast

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import tv.nomercy.player.core.plugins.cast.CastException

// Who hears a cast failure, for the classes here that are not plugins and so have no error event.
internal class CastFailureListeners {
	private val listeners = MutableStateFlow<List<(CastException) -> Unit>>(emptyList())

	fun observe(listener: (CastException) -> Unit): () -> Unit {
		listeners.update { it + listener }
		return { listeners.update { it - listener } }
	}

	fun report(failure: CastException) {
		listeners.value.forEach { it(failure) }
	}
}
