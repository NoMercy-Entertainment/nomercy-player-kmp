// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.music.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import androidx.compose.ui.unit.dp
import tv.nomercy.player.music.NMMusicPlayer
import kotlin.test.Test
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class MusicRemoteFlowTest {
	private val player = NMMusicPlayer()
	private val strings = MusicStrings()

	private fun ComposeUiTest.press(key: Key) {
		onRoot().performKeyInput { pressKey(key) }
		waitForIdle()
	}

	@Test
	fun expandAndBackKeepFocusInTheMusicControls() =
		runSkikoComposeUiTest(size = Size(960f, 540f)) {
			setContent { NMMusicPlayerView(player) }
			onNodeWithContentDescription(strings.expand).requestFocus()
			press(Key.Enter)
			onNodeWithContentDescription(strings.collapse).assertIsFocused()
			press(Key.Escape)
			onNodeWithContentDescription(strings.expand).assertIsFocused()
			onNodeWithContentDescription(strings.collapse).assertDoesNotExist()
		}

	@Test
	fun movingFromExpandToPlayMovesAVisibleRing() =
		runSkikoComposeUiTest(size = Size(960f, 540f)) {
			setContent {
				CompositionLocalProvider(LocalMusicFocusRing provides BorderStroke(2.dp, Color.Red)) {
					NMMusicPlayerView(player)
				}
			}
			val expand = onNodeWithContentDescription(strings.expand)
			expand.requestFocus()
			val play = onNodeWithContentDescription(strings.play)
			val before = play.captureToImage().toPixelMap()
			press(Key.DirectionRight)
			play.assertIsFocused()
			val after = play.captureToImage().toPixelMap()
			val center = after.width / 2
			assertTrue(after[center, 1].red > before[center, 1].red)
			assertTrue(after[center, 1].green < 0.1f)
			press(Key.DirectionLeft)
			expand.assertIsFocused()
		}
}
