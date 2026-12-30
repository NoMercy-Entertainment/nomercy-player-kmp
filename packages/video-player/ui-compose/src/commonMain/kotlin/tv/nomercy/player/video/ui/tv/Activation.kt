// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.tv

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType

internal class Activation {
	private var held = false

	fun handle(
		key: Key,
		type: KeyEventType,
		onSelect: () -> Unit,
	): Boolean {
		if (key != Key.DirectionCenter && key != Key.Enter) return false
		val pressed = type == KeyEventType.KeyDown
		val activate = pressed && !held
		held = pressed
		if (activate) onSelect()
		return true
	}
}
