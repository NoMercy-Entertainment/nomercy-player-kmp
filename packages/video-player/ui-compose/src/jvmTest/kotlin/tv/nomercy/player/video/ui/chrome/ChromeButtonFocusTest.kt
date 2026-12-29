// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.chrome

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.video.ui.chrome.menus.SETTINGS_MENU_TAG
import tv.nomercy.player.video.ui.tv.FluentIcons
import tv.nomercy.player.video.ui.tv.PlayerFocusStyle
import tv.nomercy.player.video.ui.tv.PlayerIconButton
import tv.nomercy.player.video.ui.tv.TvIconButton
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
internal class ChromeButtonFocusTest : ChromeControlsScene() {
	// --- SPC: Space stays the player's after a pointer press (da9a5cba) -------

	@Test
	fun space01_aPointerPressOnPlayPauseDoesNotLeaveItFocused() =
		runComposeUiTest {
			mount(playing = true)
			settle()

			onNodeWithTag(PLAY_PAUSE_TAG).performClick()
			settle()

			onNodeWithTag(PLAY_PAUSE_TAG).assertIsNotFocused()
		}

	@Test
	fun space02_aPointerPressOnPlayPauseStillTogglesThePlayerOnce() =
		runComposeUiTest {
			val player = mount(playing = true)
			settle()

			onNodeWithTag(PLAY_PAUSE_TAG).performClick()
			settle()

			assertEquals(PlayState.PAUSED, player.state().playState)
		}

	@Test
	fun space03_aPointerPressOnTheSettingsTriggerDoesNotLeaveItFocused() =
		runComposeUiTest {
			mount()
			settle()

			// A real mouse press: it is the one that moves focus onto the node.
			onNodeWithTag(SETTINGS_TAG).performMouseInput { click() }
			settle()

			onNodeWithTag(SETTINGS_MENU_TAG).assertExists()
			onNodeWithTag(SETTINGS_TAG).assertIsNotFocused()
		}

	@Test
	fun space08_spaceAfterAPointerPressReachesThePlayerNotTheLastButton() =
		runComposeUiTest {
			// Seek back is the probe: a Space that lands on it seeks again.
			mount(playing = true)
			settle()
			onNodeWithTag(SEEK_BACK_TAG).performMouseInput { click() }
			settle()
			val seeks: Int = backend.seeks.size

			onRoot().performKeyInput { pressKey(Key.Spacebar) }
			settle()

			assertEquals(seeks, backend.seeks.size, "Space re-pressed the button the pointer used")
		}

	@Test
	fun space06_theTelevisionButtonKeepsTheFocusAfterAPress() =
		runComposeUiTest {
			var presses = 0
			setContent {
				Box(Modifier.size(100.dp)) {
					TvIconButton(
						icon = FluentIcons.BigPlay,
						description = "press",
						onClick = { presses++ },
						modifier = Modifier.size(48.dp).testTag(BUTTON_TAG),
					)
				}
			}
			waitForIdle()
			onNodeWithTag(BUTTON_TAG).requestFocus()

			onNodeWithTag(BUTTON_TAG).performClick()

			assertEquals(1, presses)
			onNodeWithTag(BUTTON_TAG).assertIsFocused()
		}

	private fun ComposeUiTest.mountButton(style: PlayerFocusStyle): () -> Int {
		var presses = 0
		setContent {
			Box(Modifier.size(100.dp)) {
				PlayerIconButton(
					icon = FluentIcons.BigPlay,
					description = "press",
					onClick = { presses++ },
					focusStyle = style,
					modifier = Modifier.size(48.dp).testTag(BUTTON_TAG),
				)
			}
		}
		waitForIdle()
		return { presses }
	}

	@Test
	fun space04_aTelevisionPressKeepsTheFocusWhereItWas() =
		runComposeUiTest {
			val presses = mountButton(PlayerFocusStyle.Filled)
			onNodeWithTag(BUTTON_TAG).requestFocus()

			onNodeWithTag(BUTTON_TAG).performClick()

			assertEquals(1, presses())
			onNodeWithTag(BUTTON_TAG).assertIsFocused()
		}

	@Test
	fun space05_aDesktopPressGivesTheFocusBack() =
		runComposeUiTest {
			val presses = mountButton(PlayerFocusStyle.Outline)
			onNodeWithTag(BUTTON_TAG).requestFocus()

			onNodeWithTag(BUTTON_TAG).performClick()

			assertEquals(1, presses())
			onNodeWithTag(BUTTON_TAG).assertIsNotFocused()
		}
}

private const val BUTTON_TAG = "matrix-button"
