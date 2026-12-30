// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.music.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.input.key.Key
import java.awt.Container
import java.awt.KeyEventDispatcher
import java.awt.KeyboardFocusManager
import java.awt.event.KeyEvent

/** Mount beside the active visualization so the binding outlives its picker. */
@Composable
public fun VisualizerWindowKeys(
	window: Container,
	cycle: (Int) -> Unit,
) {
	val current = rememberUpdatedState(cycle)
	DisposableEffect(window) {
		val manager = KeyboardFocusManager.getCurrentKeyboardFocusManager()
		val dispatcher =
			KeyEventDispatcher { event ->
				val belongs = event.component === window || window.isAncestorOf(event.component)
				belongs && !event.isConsumed && event.dispatchCycle(current.value)
			}
		manager.addKeyEventDispatcher(dispatcher)
		onDispose { manager.removeKeyEventDispatcher(dispatcher) }
	}
}

private fun KeyEvent.dispatchCycle(cycle: (Int) -> Unit): Boolean {
	val key =
		when (keyCode) {
			KeyEvent.VK_PAGE_UP -> Key.PageUp
			KeyEvent.VK_PAGE_DOWN -> Key.PageDown
			else -> return false
		}
	return cycleKey(key, id == KeyEvent.KEY_PRESSED, cycle)
}
