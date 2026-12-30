// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.chrome

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.v2.runComposeUiTest
import tv.nomercy.player.video.ui.chrome.menus.RecordingMenuCommands
import tv.nomercy.player.video.ui.tv.tvChromeStrings
import kotlin.test.Test
import kotlin.test.assertNotEquals

@OptIn(ExperimentalTestApi::class)
class KnownControlLanguageJvmTest {
	// events-and-options/update-labels
	@Test
	fun changingLanguageUpdatesThePlayButtonAlreadyOnScreen() =
		runComposeUiTest {
			val language = mutableStateOf("en")
			val commands = RecordingMenuCommands()
			val english = tvChromeStrings("en").play
			val dutch = tvChromeStrings("nl").play
			assertNotEquals(english, dutch)

			setContent { TransportBar(ChromeState(), commands, rememberChromeStrings(language.value)) }
			onNodeWithContentDescription(english).assertIsDisplayed()

			runOnIdle { language.value = "nl" }
			onNodeWithContentDescription(dutch).assertIsDisplayed()
			onNodeWithContentDescription(english).assertDoesNotExist()
		}
}
