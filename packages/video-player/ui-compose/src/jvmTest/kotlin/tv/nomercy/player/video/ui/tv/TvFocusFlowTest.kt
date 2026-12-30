// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.tv

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import androidx.compose.ui.unit.dp
import tv.nomercy.player.core.input.PlayerKey
import tv.nomercy.player.video.tv.TvDialog
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class TvFocusFlowTest {
	private val fixture = ScreenFixture()
	private val controller = fixture.controller
	private val strings = fixture.strings
	private val screen = Size(960f, 540f)

	private fun ComposeUiTest.mount(screens: TvScreens) {
		setContent {
			CompositionLocalProvider(LocalTvScreens provides screens) {
				NMTvPlayerView(controller, fixture.transport, fixture.content, strings)
			}
			Box(Modifier.size(1.dp).testTag("outside").focusable())
		}
		waitForIdle()
	}

	private fun ComposeUiTest.press(key: Key) {
		onRoot().performKeyInput { pressKey(key) }
		waitForIdle()
	}

	@Test
	fun losingPanelFocusReturnsToTheFirstEnabledSetting() =
		runSkikoComposeUiTest(size = screen) {
			controller.openDialog(TvDialog.Settings)
			mount(TvScreens(TvPart.defaults - TvPart.LANGUAGES))
			val restart = onNodeWithContentDescription(strings.restart)
			restart.assertIsFocused()
			onNodeWithTag("outside").requestFocus()
			waitForIdle()
			restart.assertIsFocused()
		}

	@Test
	fun sidebarUsesTheFullRowAndTwoPixelInsetFocusBorder() =
		runSkikoComposeUiTest(size = screen) {
			controller.openDialog(TvDialog.Settings)
			mount(TvScreens())
			val row = onNodeWithContentDescription(strings.language)
			row.assertIsFocused()
			val pixels = row.captureToImage().toPixelMap()
			val center = pixels.width / 2
			assertEquals(280, pixels.width)
			assertTrue(pixels[center, 1].red > 0.8f)
			assertTrue(pixels[center, 2].red < 0.5f)
		}

	@Test
	fun trailerMovesTheRingBetweenBarsAndBackClosesOnlyTheTrailer() =
		runSkikoComposeUiTest(size = screen) {
			controller.dismissPreScreen()
			controller.onKey(PlayerKey.Up)
			mount(TvScreens(TvPart.defaults - TvPart.START, theme = TvTheme(focus = Color.Green)))
			assertTrue(ring(strings.play))
			press(Key.DirectionUp)
			assertFalse(ring(strings.play))
			assertTrue(ring(strings.settings))
			press(Key.Escape)
			assertEquals(0, fixture.backend.exits)
			press(Key.Escape)
			assertEquals(1, fixture.backend.exits)
			assertFalse(controller.ui.value.preScreenVisible)
		}

	private fun ComposeUiTest.ring(label: String): Boolean {
		val pixels = onNodeWithContentDescription(label).captureToImage().toPixelMap()
		val edge = pixels[pixels.width / 2, 1]
		return edge.green > 0.9f && edge.red < 0.1f
	}
}
