// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.chrome

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.video.ui.chrome.menus.SETTINGS_MENU_TAG
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
internal class ChromeMenuTriggerTest : ChromeControlsScene() {
	// --- TRG: pressing an open menu trigger closes its pane (e6b1d285) --------

	@Test
	fun trigger01_pressingTheTriggerOpensThePane() =
		runComposeUiTest {
			mount()
			settle()

			pressSettings()

			onNodeWithTag(SETTINGS_MENU_TAG).assertExists()
		}

	@Test
	fun trigger02_pressingTheTriggerAgainClosesThePane() =
		runComposeUiTest {
			mount()
			settle()
			pressSettings()

			pressSettings()

			onNodeWithTag(SETTINGS_MENU_TAG).assertDoesNotExist()
		}

	@Test
	fun trigger03_openCloseOpenLeavesThePaneOpen() =
		runComposeUiTest {
			mount()
			settle()

			pressSettings()
			onNodeWithTag(SETTINGS_MENU_TAG).assertExists()
			pressSettings()
			onNodeWithTag(SETTINGS_MENU_TAG).assertDoesNotExist()
			pressSettings()

			onNodeWithTag(SETTINGS_MENU_TAG).assertExists()
		}

	@Test
	fun trigger04_closingByTriggerDoesNotToggleTheFilm() =
		runComposeUiTest {
			val player = mount(playing = true)
			settle()
			pressSettings()

			pressSettings()

			onNodeWithTag(SETTINGS_MENU_TAG).assertDoesNotExist()
			assertEquals(PlayState.PLAYING, player.state().playState)
		}

	private fun ComposeUiTest.pressTrigger(tag: String) {
		onNodeWithTag(tag).performClick()
		settle()
	}

	@Test
	fun trigger05_theSubtitlesTriggerOpensThenClosesItsPane() =
		runComposeUiTest {
			mount()
			settle()

			pressTrigger(SUBTITLES_TAG)
			onNodeWithTag(SETTINGS_MENU_TAG).assertExists()
			pressTrigger(SUBTITLES_TAG)

			onNodeWithTag(SETTINGS_MENU_TAG).assertDoesNotExist()
		}

	@Test
	fun trigger06_theAudioTriggerOpensThenClosesItsPane() =
		runComposeUiTest {
			mount()
			settle()

			pressTrigger(AUDIO_TAG)
			onNodeWithTag(SETTINGS_MENU_TAG).assertExists()
			pressTrigger(AUDIO_TAG)

			onNodeWithTag(SETTINGS_MENU_TAG).assertDoesNotExist()
		}

	@Test
	fun trigger07_aTriggerClosedByTheOtherTriggerOpensTheOtherPane() =
		runComposeUiTest {
			val player = mount(playing = true)
			settle()
			pressTrigger(SUBTITLES_TAG)

			pressTrigger(AUDIO_TAG)

			onNodeWithTag(SETTINGS_MENU_TAG).assertExists()
			assertEquals(PlayState.PLAYING, player.state().playState)
		}
}
