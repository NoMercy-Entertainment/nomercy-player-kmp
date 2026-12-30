// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.chrome

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import tv.nomercy.player.video.tv.TvChromeItem
import tv.nomercy.player.video.ui.tv.TvChromeStrings
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class KnownChromeInputJvmTest {
	// casting/disabled
	@Test
	fun aDisabledCastOptionOffersNoRouteEvenWithAPickerInstalled() =
		runComposeUiTest {
			var requests = 0
			val exits = ChromeExits(onCast = { requests++ })
			setContent { ChromeTopBar(null, TvChromeStrings(), buttons = ChromeButtons(cast = false), exits = exits) }

			onNodeWithTag(CAST_TAG).assertDoesNotExist()
			assertEquals(0, requests)
		}

	// casting/start
	@Test
	fun pressingCastRequestsTheHostsDevicePickerOnce() =
		runComposeUiTest {
			var requests = 0
			val exits = ChromeExits(onCast = { requests++ })
			setContent { ChromeTopBar(null, TvChromeStrings(), buttons = ChromeButtons(cast = true), exits = exits) }

			onNodeWithTag(CAST_TAG).performClick()
			waitForIdle()
			assertEquals(1, requests)
		}

	// protection/markup
	@Test
	fun titleTagsAndEventAttributesStayPlainTextWithoutActions() =
		runComposeUiTest {
			val title = "<a href='https://example.com' onclick='play()'>Film</a><img onerror='pause()'>"
			setContent { ChromeTopBar(TvChromeItem(title = title), TvChromeStrings()) }

			onNodeWithTag(CHROME_TITLE_TAG).assertTextEquals(title).assertHasNoClickAction()
		}

	// protection/error-text
	@Test
	fun theVisibleErrorKeepsMarkupLiteralAndHidesEngineDetails() =
		runComposeUiTest {
			val sentence = "<b>Unavailable</b> &amp; <img onerror='play()'>"
			val detail = "<i>engine detail</i>"
			setContent { ChromeErrorOverlay(ChromeError(null, detail, readable = sentence)) }

			onNodeWithText(sentence).assertTextEquals(sentence).assertHasNoClickAction()
			onNodeWithText(detail).assertDoesNotExist()
		}
}
