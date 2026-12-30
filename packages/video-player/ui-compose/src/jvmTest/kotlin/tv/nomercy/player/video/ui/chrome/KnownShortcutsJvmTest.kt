// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.chrome

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.percentOffset
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runComposeUiTest
import tv.nomercy.player.core.device.FormFactor
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.video.NMVideoPlayer
import tv.nomercy.player.video.input.VideoKeyHandlerPlugin
import tv.nomercy.player.video.input.playerCommandsOf
import java.awt.event.KeyEvent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

@OptIn(ExperimentalTestApi::class)
internal class KnownShortcutsJvmTest : ChromeControlsScene() {
	private val present = mutableStateOf(true)
	private val movie = NMVideoPlayer(backend)

	private fun ComposeUiTest.withHandler(pauseOnHelp: Boolean = true): VideoKeyHandlerPlugin {
		val player = movie
		val ready = mutableStateOf(false)
		setContent {
			val scope = rememberCoroutineScope()
			LaunchedEffect(player) {
				player.setup()
				player.queue(items())
				player.play()
				player.addPlugin(
					VideoKeyHandlerPlugin(
						commands = playerCommandsOf(player, scope),
						capabilities = ChromeCapabilities(FormFactor.Desktop),
						cooldownMs = 0L,
						nowMs = { 0L },
					),
				)
				ready.value = true
			}
			if (ready.value && present.value) {
				CompositionLocalProvider(LocalPauseOnShortcuts provides pauseOnHelp) {
					VideoChrome(player, FormFactor.Desktop)
				}
			}
		}
		waitForIdle()
		mainClock.autoAdvance = false
		return assertIs<VideoKeyHandlerPlugin>(player.getPlugin("key-handler"))
	}

	private fun ComposeUiTest.openHelp() {
		onNodeWithTag(SHORTCUTS_TAG).assertDoesNotExist()
		windowKey(KeyEvent.VK_SLASH, '?', KeyEvent.SHIFT_DOWN_MASK)
		onNodeWithTag(SHORTCUTS_TAG).assertExists()
	}

	@Test
	fun anAppCanKeepPlayingWhileHelpIsOpen() =
		runComposeUiTest {
			withHandler(pauseOnHelp = false)
			openHelp()
			assertEquals(PlayState.PLAYING, movie.state().playState)
			windowKey(KeyEvent.VK_ESCAPE, KeyEvent.CHAR_UNDEFINED)
			assertEquals(PlayState.PLAYING, movie.state().playState)
		}

	@Test
	fun closingHelpRestoresOnlyPlaybackItPaused() =
		runComposeUiTest {
			val player = mount()
			openHelp()
			assertEquals(PlayState.PAUSED, player.state().playState)
			windowKey(KeyEvent.VK_ESCAPE, KeyEvent.CHAR_UNDEFINED)
			assertEquals(PlayState.PLAYING, player.state().playState)
			windowKey(KeyEvent.VK_SPACE, ' ')
			assertEquals(PlayState.PAUSED, player.state().playState)
			openHelp()
			windowKey(KeyEvent.VK_ESCAPE, KeyEvent.CHAR_UNDEFINED)
			assertEquals(PlayState.PAUSED, player.state().playState)
		}

	// access-and-input/help-close
	@Test
	fun escapeClosesTheShortcutGuide() =
		runComposeUiTest {
			mount()
			openHelp()
			windowKey(KeyEvent.VK_ESCAPE, KeyEvent.CHAR_UNDEFINED)
			onNodeWithTag(SHORTCUTS_TAG).assertDoesNotExist()
		}

	// access-and-input/help-cleanup
	@Test
	fun removingThePlayerRemovesItsOpenGuide() =
		runComposeUiTest {
			withHandler()
			openHelp()
			runOnIdle { present.value = false }
			settle()
			onNodeWithTag(SHORTCUTS_TAG).assertDoesNotExist()
			runOnIdle { present.value = true }
			settle()
			onNodeWithTag(DESKTOP_CHROME_TAG).assertExists()
			onNodeWithTag(SHORTCUTS_TAG).assertDoesNotExist()
		}

	// access-and-input/help-filter
	@Test
	fun unbindingMuteRemovesItsEntryFromTheGuide() =
		runComposeUiTest {
			val keys = withHandler()
			openHelp()
			onNodeWithText("M").assertExists()
			windowKey(KeyEvent.VK_ESCAPE, KeyEvent.CHAR_UNDEFINED)
			runOnIdle { keys.unbind("m") }
			openHelp()
			onNodeWithText("M").assertDoesNotExist()
			onNodeWithText("F").assertExists()
		}

	// access-and-input/help-backdrop
	@Test
	fun onlyClicksOutsideTheShortcutCardDismissIt() =
		runComposeUiTest {
			mount()
			openHelp()
			val guide = onNodeWithTag(SHORTCUTS_TAG)
			guide.performMouseInput { click(percentOffset(0.01f, 0.01f)) }
			settle()
			guide.assertDoesNotExist()
			openHelp()
			guide.performMouseInput { click(center) }
			settle()
			guide.assertExists()
		}

	private fun ComposeUiTest.checkGuideFocus() {
		val inside = hasAnyAncestor(hasTestTag(SHORTCUTS_TAG))
		onNode(inside and isFocused() and isEnabled(), useUnmergedTree = true).assertExists()
	}

	// access-and-input/help-focus
	@Test
	fun openingHelpFocusesAnEnabledControlInsideIt() =
		runComposeUiTest {
			mount()
			openHelp()
			checkGuideFocus()
		}

	// access-and-input/typing
	// access-and-input/editing
	@Test
	fun typingInAnEditorLeavesPlaybackAlone() =
		runComposeUiTest {
			val player = NMVideoPlayer(backend)
			val text = mutableStateOf("")
			setContent {
				LaunchedEffect(player) {
					player.setup()
					player.queue(items())
					player.play()
				}
				Box {
					VideoChrome(player, FormFactor.Desktop)
					BasicTextField(text.value, { text.value = it }, Modifier.testTag("editor"))
				}
			}
			waitForIdle()
			val editor = onNodeWithTag("editor")
			editor.requestFocus()
			waitForIdle()
			editor.assertIsFocused()
			assertEquals(PlayState.PLAYING, player.state().playState)
			windowKey(KeyEvent.VK_SPACE, ' ')
			assertEquals(PlayState.PLAYING, player.state().playState)
			onNodeWithTag(DESKTOP_CHROME_TAG).requestFocus()
			waitForIdle()
			windowKey(KeyEvent.VK_SPACE, ' ')
			assertEquals(PlayState.PAUSED, player.state().playState)
		}

	// access-and-input/disable-keys
	@Test
	fun disablingShortcutsBlocksPlaybackAndSoundUntilEnabledAgain() =
		runComposeUiTest {
			val keys = withHandler()
			runOnIdle { keys.disable() }
			windowKey(KeyEvent.VK_SPACE, ' ')
			windowKey(KeyEvent.VK_M, 'm')
			assertEquals(PlayState.PLAYING, movie.state().playState)
			assertEquals(false, movie.state().muted)
			runOnIdle { keys.enable() }
			windowKey(KeyEvent.VK_SPACE, ' ')
			windowKey(KeyEvent.VK_M, 'm')
			assertEquals(PlayState.PAUSED, movie.state().playState)
			assertEquals(true, movie.state().muted)
		}

	// access-and-input/mute-key
	@Test
	fun pressingMTwiceMutesThenRestoresSound() =
		runComposeUiTest {
			withHandler()
			assertEquals(false, movie.state().muted)
			windowKey(KeyEvent.VK_M, 'm')
			assertEquals(true, movie.state().muted)
			windowKey(KeyEvent.VK_M, 'm')
			assertEquals(false, movie.state().muted)
		}
}
