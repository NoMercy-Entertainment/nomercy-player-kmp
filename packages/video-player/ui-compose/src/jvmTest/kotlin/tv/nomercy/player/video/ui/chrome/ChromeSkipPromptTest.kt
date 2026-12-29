// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.chrome

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runComposeUiTest
import tv.nomercy.player.core.media.Chapter
import kotlin.test.Test

@OptIn(ExperimentalTestApi::class)
internal class ChromeSkipPromptTest : ChromeControlsScene() {
	// --- SKP: the skip prompt waits while a menu is open (9a1d27b9) -----------

	@Test
	fun skipPrompt01_insideAnOpeningWithNoMenuThePromptIsOffered() =
		runComposeUiTest {
			mount()
			settle()

			onNodeWithTag(SKIP_INTRO_TAG).assertExists()
		}

	@Test
	fun skipPrompt02_withAMenuOpenThePromptIsNotDrawn() =
		runComposeUiTest {
			mount()
			settle()
			pressSettings()

			onNodeWithTag(SKIP_INTRO_TAG).assertDoesNotExist()
		}

	@Test
	fun skipPrompt03_whenTheMenuClosesThePromptReturns() =
		runComposeUiTest {
			mount()
			settle()
			pressSettings()
			pressSettings()

			onNodeWithTag(SKIP_INTRO_TAG).assertExists()
		}

	@Test
	fun skipPrompt04_whenAutoSkipIsOnThereIsNoPromptAtAll() =
		runComposeUiTest {
			mount(autoSkip = true)
			settle()

			onNodeWithTag(SKIP_INTRO_TAG).assertDoesNotExist()
		}

	@Test
	fun skipPrompt05_aDismissingPictureTapBringsThePromptBack() =
		runComposeUiTest {
			mount()
			settle()
			pressSettings()
			pressPicture()

			onNodeWithTag(SKIP_INTRO_TAG).assertExists()
		}

	@Test
	fun skipPrompt06_insideACreditsChapterTheOutroPromptIsOfferedAndHidesWithAMenu() =
		runComposeUiTest {
			// A credits chapter under the playhead; the duration is not known yet, so
			// neither playlist guard applies.
			mount(chapters = listOf(Chapter(0.0, "Credits"), Chapter(90.0, "Episode")))
			settle()
			onNodeWithTag(SKIP_OUTRO_TAG).assertExists()

			pressSettings()

			onNodeWithTag(SKIP_OUTRO_TAG).assertDoesNotExist()
		}

	@Test
	fun skipPrompt07_switchingAutoSkipOnWhileThePromptIsUpTakesThePromptAway() =
		runComposeUiTest {
			mount()
			settle()
			onNodeWithTag(SKIP_INTRO_TAG).assertExists()

			runOnIdle { autoSkipOn.value = true }
			settle()

			onNodeWithTag(SKIP_INTRO_TAG).assertDoesNotExist()
		}
}
