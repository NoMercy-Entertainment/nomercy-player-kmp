// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.chrome.menus

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.v2.runComposeUiTest
import tv.nomercy.player.video.ui.chrome.ChromeState
import kotlin.test.Test

@OptIn(ExperimentalTestApi::class)
class RestSpeedMenuTest {
	// sound/speed-menu
	@Test
	fun onlyTheCurrentSpeedIsSelected() = checkSelection(1.5f, "1.5×")

	// sound/speed-extra
	@Test
	fun aCustomSpeedHasASelectedRow() = checkSelection(1.3f, "1.3×")

	private fun checkSelection(
		rate: Float,
		label: String,
	) =
		runComposeUiTest {
			val strings = MenuStrings()
			val commands = RecordingMenuCommands()
			setContent {
				SettingsMenu(ChromeState(rate = rate), commands, MenuState.Speed, onMenuChange = {}, strings = strings)
			}
			onNodeWithContentDescription(strings.normalSpeed).assertIsNotSelected()
			onNodeWithContentDescription(label).assertIsDisplayed().assertIsSelected()
		}
}
