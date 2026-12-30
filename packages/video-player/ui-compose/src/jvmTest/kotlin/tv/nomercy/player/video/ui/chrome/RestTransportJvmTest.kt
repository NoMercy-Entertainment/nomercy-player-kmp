// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.chrome

import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.v2.runComposeUiTest
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.video.ui.tv.TvChromeStrings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
internal class RestTransportJvmTest : ChromeControlsScene() {
	// access-and-input/play-icon
	@Test
	fun thePlayTriangleBecomesTwoPauseBarsWhilePlaying() =
		runComposeUiTest {
			val player = mount(playing = false)
			settle()
			assertEquals(PlayState.PAUSED, player.state().playState)
			val triangle = glyphRows()
			assertTrue(triangle[1].last() > triangle.first().last(), "play widens toward the tip")
			assertTrue(triangle[1].last() > triangle.last().last(), "play narrows below the tip")

			onNodeWithTag(PLAY_PAUSE_TAG).performClick()
			settle()

			assertEquals(PlayState.PLAYING, player.state().playState)
			val bars = glyphRows()
			assertTrue(bars.first().isNotEmpty())
			assertEquals(bars.first(), bars[1], "the pause bars have straight sides")
			assertEquals(bars.first(), bars.last())
			assertEquals(2, 1 + bars[1].zipWithNext().count { (left, right) -> right > left + 1 })
		}

	// Sample the white strokes above, at and below the center of the button.
	private fun ComposeUiTest.glyphRows(): List<List<Int>> {
		val pixels = onNodeWithTag(PLAY_PAUSE_TAG).captureToImage().toPixelMap()
		val middle = pixels.height / 2
		val offset = pixels.height / 10
		return listOf(middle - offset, middle, middle + offset).map { y ->
			(0 until pixels.width).filter { x -> pixels[x, y].red > 0.5f }
		}
	}

	// access-and-input/tooltip
	@Test
	fun hoveringOverPauseShowsItsExplanationUntilThePointerLeaves() =
		runComposeUiTest {
			val strings = TvChromeStrings()
			mount(strings = strings)
			settle()
			val button = onNodeWithTag(PLAY_PAUSE_TAG)
			val explanation = onNodeWithText(strings.pause)
			explanation.assertDoesNotExist()

			button.performMouseInput { enter(center) }
			mainClock.advanceTimeBy(ChromeTooltip.DELAY_MS)
			settle()
			explanation.assertIsDisplayed()

			button.performMouseInput { exit() }
			settle()
			explanation.assertDoesNotExist()
		}
}
