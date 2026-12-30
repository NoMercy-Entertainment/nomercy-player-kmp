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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import androidx.compose.ui.unit.dp
import tv.nomercy.player.core.input.PlayerKey
import tv.nomercy.player.video.tv.TvChapter
import tv.nomercy.player.video.tv.TvDialog
import tv.nomercy.player.video.ui.chrome.ChromeState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class TvRemoteFlowTest {
	private val fixture = ScreenFixture()
	private val controller = fixture.controller
	private val strings = fixture.strings
	private var feedback by mutableStateOf(ChromeState())
	private val screen = Size(960f, 540f)

	private fun ComposeUiTest.mount(settings: List<TvSetting> = emptyList()) {
		setContent {
			CompositionLocalProvider(LocalTvScreens provides TvScreens(settings = settings, feedback = feedback)) {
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
	fun remoteOpensSettingsReturnsToPlaybackAndExitsOnce() =
		runSkikoComposeUiTest(size = screen) {
			mount()
			onNodeWithContentDescription(strings.play).assertIsFocused()
			captureFrame("remoteStart", screen)
			press(Key.Enter)
			assertEquals(1, fixture.backend.plays)
			press(Key.DirectionUp)
			press(Key.DirectionUp)
			onNodeWithContentDescription(strings.settings).assertIsFocused()
			captureFrame("remoteBars", screen)
			press(Key.Enter)
			onNodeWithContentDescription(strings.language).assertIsFocused()
			captureFrame("remoteSettings", screen)
			press(Key.Escape)
			onNodeWithContentDescription(strings.play).assertIsFocused()
			press(Key.Escape)
			assertFalse(controller.ui.value.controlsVisible)
			press(Key.Escape)
			assertTrue(controller.ui.value.preScreenVisible)
			assertEquals(0, fixture.backend.exits)
			press(Key.Escape)
			assertEquals(1, fixture.backend.exits)
		}

	@Test
	fun waitingShowsOnlyFeedbackUntilThePictureOrMenuArrives() =
		runSkikoComposeUiTest(size = screen) {
			controller.dismissPreScreen()
			mount()
			feedback = feedback.copy(buffering = true)
			onNodeWithText(strings.buffering).assertExists()
			onNodeWithTag(BOTTOM_BAR_TAG).assertDoesNotExist()
			onNodeWithTag(TV_TOP_BAR_TAG).assertDoesNotExist()
			controller.openDialog(TvDialog.Settings)
			onNodeWithText(strings.buffering).assertDoesNotExist()
			feedback = feedback.copy(buffering = false)
			controller.onBack()
			onNodeWithText(strings.buffering).assertDoesNotExist()
			feedback = feedback.copy(buffering = true)
			onNodeWithText(strings.buffering).assertExists()
			feedback = feedback.copy(buffering = false)
			onNodeWithText(strings.buffering).assertDoesNotExist()
		}

	@Test
	fun playDuringAWaitStartsOnceWhenThePictureArrives() =
		runSkikoComposeUiTest(size = screen) {
			feedback = feedback.copy(buffering = true)
			mount()
			onNodeWithText(strings.buffering).assertDoesNotExist()
			press(Key.Enter)
			feedback = feedback.copy(buffering = false, playing = true)
			waitForIdle()
			assertEquals(1, fixture.backend.plays)
			assertTrue(fixture.backend.playing)
			assertFalse(controller.ui.value.preScreenVisible)
		}

	@Test
	fun disabledTracksStayVisibleAndArrowsSkipThemBothWays() =
		runSkikoComposeUiTest(size = screen) {
			controller.openDialog(TvDialog.Settings)
			val unavailable = TvSetting("Unavailable", null, enabled = false) { fixture.backend.play() }
			mount(listOf(unavailable, TvSetting("Plugin", null) { fixture.backend.next() }))
			onNodeWithContentDescription(unavailable.label).assertIsNotEnabled()
			onNodeWithContentDescription(strings.subtitles).assertIsNotEnabled()
			repeat(2) {
				press(Key.DirectionDown)
				onNodeWithContentDescription("Plugin").assertIsFocused()
				press(Key.DirectionUp)
				onNodeWithContentDescription(strings.language).assertIsFocused()
			}
			press(Key.DirectionDown)
			press(Key.Enter)
			assertEquals(1, fixture.backend.advances)
		}

	@Test
	fun everyPluginRowHasAWayInAndOutInBothDirections() =
		runSkikoComposeUiTest(size = screen) {
			val labels = List(12) { index -> "Action $index" }
			val rows = labels.map { label -> TvSetting(label, null) { fixture.backend.next() } }
			controller.openDialog(TvDialog.Settings)
			mount(rows)
			val route = listOf(strings.language) + labels + strings.restart
			for (label in route.drop(1)) {
				press(Key.DirectionDown)
				onNodeWithContentDescription(label).assertIsFocused()
			}
			for (label in route.asReversed().drop(1)) {
				press(Key.DirectionUp)
				onNodeWithContentDescription(label).assertIsFocused()
			}
			press(Key.Escape)
			onNodeWithContentDescription(strings.play).assertIsFocused()
		}

	private fun ComposeUiTest.ending() {
		feedback =
			ChromeState(
				timeSeconds = 520.0,
				durationSeconds = 600.0,
				queueSize = 2,
				chapters = listOf(TvChapter(510.0, "ED"), TvChapter(570.0, "Scene")),
			)
		controller.dismissPreScreen()
		controller.onKey(PlayerKey.Right)
		mount()
		controller.commitSeek(520f)
		waitForIdle()
		press(Key.DirectionUp)
		onNodeWithText(strings.skipOutro).assertIsFocused()
	}

	@Test
	fun nextIsClickableAfterTheScrubberAndFocusLoss() =
		runSkikoComposeUiTest(size = screen) {
			ending()
			onNodeWithTag("outside").requestFocus()
			waitForIdle()
			onNodeWithText(strings.next).performClick()
			assertEquals(1, fixture.backend.advances)
			assertEquals(520f, fixture.backend.position)
		}

	@Test
	fun anEndingRecoversAfterFocusLeavesThePlayer() =
		runSkikoComposeUiTest(size = screen) {
			ending()
			onNodeWithTag("outside").requestFocus()
			waitForIdle()
			onNodeWithText(strings.skipOutro).assertIsFocused()
			press(Key.Enter)
			assertEquals(570f, fixture.backend.position)
		}

	@Test
	fun openingAndEndingShareThePillAndClearTheBarOnOppositeSides() =
		runSkikoComposeUiTest(size = screen) {
			feedback =
				ChromeState(
					timeSeconds = 10.0,
					durationSeconds = 600.0,
					queueIndex = 1,
					queueSize = 3,
					chapters = listOf(TvChapter(0.0, "OP"), TvChapter(90.0, "Scene")),
				)
			controller.dismissPreScreen()
			mount()
			val opening = onNodeWithText(strings.skipIntro)
			opening.assertIsFocused()
			captureFrame("remoteIntro", screen)
			val bounds = opening.fetchSemanticsNode().boundsInRoot
			assertEquals(52f, bounds.left)
			assertEquals(screen.height - 88f, bounds.bottom)
			val pixels = opening.captureToImage().toPixelMap()
			assertTrue(pixels[0, 0].alpha < 0.1f)
			assertTrue(pixels[10, pixels.height / 2].red > 0.9f)
			feedback = feedback.copy(timeSeconds = 540.0, chapters = listOf(TvChapter(510.0, "ED")))
			val next = onNodeWithText(strings.next)
			next.assertIsFocused()
			val ending = next.fetchSemanticsNode().boundsInRoot
			assertEquals(screen.width - 52f, ending.right)
			assertEquals(bounds.bottom, ending.bottom)
			assertEquals(bounds.height, ending.height)
			controller.openDialog(TvDialog.Settings)
			next.assertDoesNotExist()
		}

	@Test
	fun bothBarsReachTheEndingAfterScrubbing() =
		runSkikoComposeUiTest(size = screen) {
			ending()
			captureFrame("remoteEnding", screen)
			press(Key.DirectionUp)
			onNodeWithContentDescription(strings.settings).assertIsFocused()
			press(Key.DirectionDown)
			onNodeWithText(strings.skipOutro).assertIsFocused()
			press(Key.DirectionDown)
			onNodeWithContentDescription(strings.play).assertIsFocused()
			press(Key.DirectionUp)
			press(Key.Enter)
			assertEquals(570f, fixture.backend.position)
			assertEquals(0, fixture.backend.advances)
		}

	@Test
	fun horizontalArrowsReachNextWithoutStartingAnotherSeek() =
		runSkikoComposeUiTest(size = screen) {
			ending()
			press(Key.DirectionRight)
			press(Key.DirectionLeft)
			onNodeWithText(strings.skipOutro).assertIsFocused()
			press(Key.DirectionRight)
			press(Key.Enter)
			assertEquals(1, fixture.backend.advances)
			assertEquals(520f, fixture.backend.position)
			assertFalse(controller.ui.value.seekMode)
		}
}
