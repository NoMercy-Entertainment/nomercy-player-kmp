// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.tv

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type

/** Selects on the press itself, once, also when focus moves to another row while the key is held. */
internal class Activation(
	private val keys: Set<Key> = setOf(Key.DirectionCenter, Key.Enter),
) {
	private var held = false

	fun reset() {
		held = false
	}

	fun consumeRepeat(event: KeyEvent): Boolean {
		if (event.key !in keys) return false
		val pressed = event.type == KeyEventType.KeyDown
		val repeated = held || isRepeat(event)
		held = pressed
		return pressed && repeated
	}

	fun handle(
		event: KeyEvent,
		onSelect: () -> Unit,
	): Boolean {
		if (event.key !in keys) return false
		if (!consumeRepeat(event) && held) onSelect()
		return true
	}
}
