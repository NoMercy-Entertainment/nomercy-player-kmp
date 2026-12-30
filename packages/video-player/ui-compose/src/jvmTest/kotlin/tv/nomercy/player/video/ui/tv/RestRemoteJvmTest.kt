// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.tv

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runComposeUiTest
import tv.nomercy.player.core.errors.CoreErrorCodes
import tv.nomercy.player.core.errors.ErrorScope
import tv.nomercy.player.core.errors.ScopeKind
import tv.nomercy.player.core.errors.Severity
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.PlayerErrorEvent
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.video.NMVideoPlayer
import tv.nomercy.player.video.ui.chrome.ChromeTestItem
import tv.nomercy.player.video.ui.chrome.ERROR_TAG
import tv.nomercy.player.video.ui.chrome.RecordingVideoBackend
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class RestRemoteJvmTest {
	private val strings = TvChromeStrings()

	private fun ComposeUiTest.watch(): NMVideoPlayer {
		val player = NMVideoPlayer(RecordingVideoBackend())
		setContent {
			val chrome = rememberTvChrome(player)
			LaunchedEffect(player) {
				player.setup()
				player.queue(listOf(ChromeTestItem("first"), ChromeTestItem("second")))
				player.play()
				chrome.controller.dismissPreScreen()
			}
			NMTvPlayerView(chrome.controller, chrome.transport, chrome.content, strings, player = player)
		}
		waitForIdle()
		assertEquals(PlayState.PLAYING, player.state().playState)
		onNodeWithTag(ROOT_TAG).requestFocus()
		return player
	}

	// access-and-input/error-focus
	@Test
	fun aPlaybackErrorFocusesAnActionThatClearsTheError() =
		runComposeUiTest {
			val player = watch()
			val failure = PlayerErrorEvent(CoreErrorCodes.NOT_FOUND, "gone", Severity.ERROR, ErrorScope(ScopeKind.BACKEND))
			runOnIdle { player.emit(CoreEvents.Error, failure) }
			onNodeWithTag(ERROR_TAG).assertIsDisplayed()

			val recovery = onNode(isFocused() and hasClickAction())
			recovery.assertIsDisplayed().assertIsEnabled()
			recovery.performKeyInput { pressKey(Key.Enter) }
			onNodeWithTag(ERROR_TAG).assertDoesNotExist()
		}

	// access-and-input/tv-direction
	@Test
	fun arrowsMoveFocusAcrossAndBetweenVisibleControlRows() =
		runComposeUiTest {
			watch()
			onNodeWithTag(ROOT_TAG).performKeyInput { pressKey(Key.DirectionUp) }
			val destinations =
				listOf(
					move(strings.pause, Key.DirectionUp),
					move(strings.settings, Key.DirectionRight),
					move(strings.next, Key.DirectionLeft),
					move(strings.settings, Key.DirectionDown),
				)
			assertEquals(listOf(strings.settings, strings.next, strings.settings, strings.pause), destinations)
		}

	private fun ComposeUiTest.move(
		label: String,
		key: Key,
	): String? {
		onNodeWithContentDescription(label).assertIsDisplayed().requestFocus().assertIsFocused()
		onNodeWithTag(ROOT_TAG).performKeyInput { pressKey(key) }
		val focused = onNode(isFocused()).assertIsDisplayed().fetchSemanticsNode()
		return focused.config.getOrElse(SemanticsProperties.ContentDescription) { emptyList() }.singleOrNull()
	}

	// access-and-input/held-key
	@Test
	fun holdingSelectPausesOnlyOnceUntilReleased() =
		runComposeUiTest {
			val player = watch()
			val transitions = mutableListOf<PlayState>()
			player.on(CoreEvents.Play) { transitions += PlayState.PLAYING }
			player.on(CoreEvents.Pause) { transitions += PlayState.PAUSED }
			val remote = onNodeWithTag(ROOT_TAG)
			remote.performKeyInput {
				keyDown(Key.Enter)
				advanceEventTime(1_000L)
				keyUp(Key.Enter)
			}
			waitForIdle()
			assertEquals(listOf(PlayState.PAUSED), transitions)

			remote.performKeyInput { pressKey(Key.Enter) }
			waitForIdle()
			assertEquals(listOf(PlayState.PAUSED, PlayState.PLAYING), transitions)
		}
}
