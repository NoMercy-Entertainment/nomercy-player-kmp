// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.music.ui

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import java.awt.Canvas
import java.awt.KeyboardFocusManager
import java.awt.Panel
import java.awt.event.KeyEvent
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class VisualizerCycleKeysTest {
	@Test
	fun onlyTheActiveDesktopWindowCyclesEvenWithoutComposeFocus() =
		runComposeUiTest {
			val window = Panel()
			val content = Canvas()
			window.add(content)
			var active by mutableStateOf(true)
			var position = 0
			setContent {
				if (active) VisualizerWindowKeys(window) { position += it }
			}
			waitForIdle()
			dispatch(content, KeyEvent.VK_PAGE_DOWN)
			assertEquals(1, position)
			dispatch(Canvas(), KeyEvent.VK_PAGE_UP)
			assertEquals(1, position)
			dispatch(content, KeyEvent.VK_PAGE_UP)
			assertEquals(0, position)
			active = false
			waitForIdle()
			dispatch(content, KeyEvent.VK_PAGE_DOWN)
			assertEquals(0, position)
		}

	private fun dispatch(
		source: Canvas,
		code: Int,
	) {
		val event = KeyEvent(source, KeyEvent.KEY_PRESSED, 1L, 0, code, KeyEvent.CHAR_UNDEFINED)
		KeyboardFocusManager.getCurrentKeyboardFocusManager().dispatchEvent(event)
	}

	@Test
	fun cyclingFollowsTheWindowAcrossMenuClosureAndStopsOnDisposal() =
		runComposeUiTest {
			var menu by mutableStateOf(true)
			var active by mutableStateOf(true)
			var mounted by mutableStateOf(true)
			var position = 0
			setContent {
				val window = if (mounted) Modifier.visualizerCycleKeys(active) { position += it } else Modifier
				Box(window) {
					if (menu) Box(Modifier.size(10.dp).testTag("picker").focusable())
					Box(Modifier.size(10.dp).testTag("content").focusable())
				}
			}
			onNodeWithTag("picker").requestFocus()
			onRoot().performKeyInput { pressKey(Key.PageDown) }
			assertEquals(1, position)
			menu = false
			onNodeWithTag("content").requestFocus()
			onRoot().performKeyInput { pressKey(Key.PageUp) }
			assertEquals(0, position)
			active = false
			onRoot().performKeyInput { pressKey(Key.PageUp) }
			assertEquals(0, position)
			active = true
			mounted = false
			onRoot().performKeyInput { pressKey(Key.PageDown) }
			assertEquals(0, position)
		}
}
