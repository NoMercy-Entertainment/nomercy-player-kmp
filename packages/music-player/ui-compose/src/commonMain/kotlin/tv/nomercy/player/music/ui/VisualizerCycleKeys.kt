// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.music.ui

import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type

/** Install on the window root so the selected preset follows the active visualizer across focus changes. */
public fun Modifier.visualizerCycleKeys(
	active: Boolean,
	cycle: (Int) -> Unit,
): Modifier {
	if (!active) return this
	return onPreviewKeyEvent { event -> cycleKey(event.key, event.type == KeyEventType.KeyDown, cycle) }
}

internal fun cycleKey(
	key: Key,
	pressed: Boolean,
	cycle: (Int) -> Unit,
): Boolean {
	val step =
		when (key) {
			Key.PageUp -> -1
			Key.PageDown -> 1
			else -> return false
		}
	if (pressed) cycle(step)
	return true
}
