// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.chrome

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.percentOffset
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.withKeyDown
import tv.nomercy.player.core.device.FormFactor
import tv.nomercy.player.core.input.KeyHandlerScope
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.video.FullscreenState
import tv.nomercy.player.video.NMVideoPlayer
import tv.nomercy.player.video.input.TvKeyHandlerPlugin
import tv.nomercy.player.video.input.VideoKeyHandlerPlugin
import tv.nomercy.player.video.input.playerCommandsOf
import tv.nomercy.player.video.ui.NMVideoPlayerView
import java.awt.Canvas
import java.awt.KeyboardFocusManager
import java.awt.event.KeyEvent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

@OptIn(ExperimentalTestApi::class)
internal class RemoteKeysJvmTest : ChromeControlsScene() {
	// controls-2/desktop-picture-click-does-nothing
	@Test
	fun oneClickPausesAndTwoExpandWithoutResuming() =
		runComposeUiTest {
			val player = mount()
			settle()
			pressPicture()
			assertEquals(PlayState.PAUSED, player.state().playState)
			assertEquals(FullscreenState.OFF, player.fullscreen())
			onNodeWithTag(POINTER_CLICK_TAG).performMouseInput {
				advanceEventTime(500L)
				doubleClick(percentOffset(0.3f, 0.3f))
			}
			settle()
			assertEquals(FullscreenState.ON, player.fullscreen())
			assertEquals(PlayState.PAUSED, player.state().playState)
		}

	// controls-2/shortcuts-die-after-click
	@Test
	fun windowShortcutsSurvivePictureAndButtonClicks() =
		runComposeUiTest {
			val player = mount()
			settle()
			pressPicture()
			assertEquals(PlayState.PAUSED, player.state().playState)
			windowKey(KeyEvent.VK_SPACE, ' ')
			assertEquals(PlayState.PLAYING, player.state().playState)
			onNodeWithTag(FULLSCREEN_TAG).performMouseInput { click() }
			settle()
			assertEquals(FullscreenState.ON, player.fullscreen())
			windowKey(KeyEvent.VK_F, 'f')
			assertEquals(FullscreenState.OFF, player.fullscreen())
		}

	private fun ComposeUiTest.windowKey(
		code: Int,
		character: Char,
		modifiers: Int = 0,
	) {
		runOnIdle {
			val event = KeyEvent(Canvas(), KeyEvent.KEY_PRESSED, 1L, modifiers, code, character)
			KeyboardFocusManager.getCurrentKeyboardFocusManager().dispatchEvent(event)
		}
		settle()
	}

	// system-setup/meta-keys-ignored
	@Test
	fun metaSpaceLeavesPlaybackAlone() =
		runComposeUiTest {
			val player = mount()
			settle()
			val chrome = onNodeWithTag(DESKTOP_CHROME_TAG)
			chrome.requestFocus()
			chrome.performKeyInput { withKeyDown(Key.MetaLeft) { pressKey(Key.Spacebar) } }
			settle()
			assertEquals(PlayState.PLAYING, player.state().playState)
			chrome.performKeyInput { pressKey(Key.Spacebar) }
			settle()
			assertEquals(PlayState.PAUSED, player.state().playState)
		}

	// system-setup/help-key-on-tv
	@Test
	fun shiftAndTheHelpKeyOpenShortcuts() =
		runComposeUiTest {
			val player = NMVideoPlayer(backend)
			setContent {
				LaunchedEffect(player) {
					player.setup()
					val handler =
						TvKeyHandlerPlugin(
							commands = playerCommandsOf(player, this),
							capabilities = ChromeCapabilities(FormFactor.Tv),
							nowMs = { 0L },
							scope = KeyHandlerScope.Window,
						)
					player.addPlugin(handler)
				}
				VideoChrome(player, FormFactor.Desktop)
			}
			waitForIdle()
			onNodeWithTag(SHORTCUTS_TAG).assertDoesNotExist()
			windowKey(KeyEvent.VK_SLASH, '?', KeyEvent.SHIFT_DOWN_MASK)
			onNodeWithTag(SHORTCUTS_TAG).assertExists()
		}

	// controls-2/default-setup-missing-input
	@Test
	fun defaultControlsAcceptKeysOnDesktopAndTapsOnTouchScreens() =
		runComposeUiTest {
			val player = NMVideoPlayer(backend)
			val factor = mutableStateOf(FormFactor.Desktop)
			setContent {
				LaunchedEffect(player) {
					player.setup()
					player.queue(items())
					player.play()
				}
				NMVideoPlayerView(player, capabilities = ChromeCapabilities(factor.value))
			}
			waitForIdle()
			onNodeWithTag(TRANSPORT_BAR_TAG).assertExists()
			val chrome = onNodeWithTag(DESKTOP_CHROME_TAG)
			chrome.requestFocus()
			chrome.performKeyInput { pressKey(Key.Spacebar) }
			waitForIdle()
			assertEquals(PlayState.PAUSED, player.state().playState)
			for (touch in listOf(FormFactor.Phone, FormFactor.Tablet)) {
				runOnIdle { factor.value = touch }
				waitForIdle()
				onNodeWithTag(TRANSPORT_BAR_TAG).assertExists()
				onNodeWithTag(TOUCH_ZONES_TAG).assertExists()
			}
		}

	// system-setup/host-key-handler-is-used
	@Test
	fun theHostBindingOnlyWorksWhileEnabled() =
		runComposeUiTest {
			val player = NMVideoPlayer(backend)
			val ready = mutableStateOf(false)
			setContent {
				LaunchedEffect(player) {
					player.setup()
					val keys =
						VideoKeyHandlerPlugin(
							commands = playerCommandsOf(player, this),
							capabilities = ChromeCapabilities(FormFactor.Desktop),
							cooldownMs = 0L,
							nowMs = { 0L },
						)
					player.addPlugin(keys)
					keys.bind("z") { player.toggleFullscreen() }
					ready.value = true
				}
				if (ready.value) VideoChrome(player, FormFactor.Desktop)
			}
			waitForIdle()
			val handler = assertIs<VideoKeyHandlerPlugin>(player.getPlugin("key-handler"))
			windowKey(KeyEvent.VK_Z, 'z')
			assertEquals(FullscreenState.ON, player.fullscreen())
			runOnIdle { handler.disable() }
			windowKey(KeyEvent.VK_Z, 'z')
			assertEquals(FullscreenState.ON, player.fullscreen())
			runOnIdle { handler.enable() }
			windowKey(KeyEvent.VK_Z, 'z')
			assertEquals(FullscreenState.OFF, player.fullscreen())
		}

	// system-setup/desktop-ui-plugin-registered
	@Test
	fun registeredDesktopControlsHonorShowHoldAndHide() =
		runComposeUiTest {
			val player = NMVideoPlayer(backend)
			val ready = mutableStateOf(false)
			setContent {
				LaunchedEffect(player) {
					player.setup()
					player.addPlugin(VideoUiPlugin(VideoUiOptions(FormFactor.Desktop)))
					player.queue(items())
					player.play()
					ready.value = true
				}
				if (ready.value) VideoChrome(player, FormFactor.Desktop)
			}
			waitForIdle()
			val plugin = assertIs<VideoUiPlugin>(player.getPlugin("desktop-ui"))
			runOnIdle { plugin.hideChrome() }
			onNodeWithTag(TRANSPORT_BAR_TAG).assertDoesNotExist()
			runOnIdle { plugin.showChrome() }
			onNodeWithTag(TRANSPORT_BAR_TAG).assertExists()
			runOnIdle {
				plugin.holdChrome()
				plugin.hideChrome()
			}
			onNodeWithTag(TRANSPORT_BAR_TAG).assertExists()
			runOnIdle {
				plugin.releaseChrome()
				plugin.hideChrome()
			}
			onNodeWithTag(TRANSPORT_BAR_TAG).assertDoesNotExist()
		}
}
