// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.chrome

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.unit.dp
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.video.FullscreenState
import tv.nomercy.player.video.NMVideoPlayer
import tv.nomercy.player.video.PipState
import tv.nomercy.player.video.TheaterState
import tv.nomercy.player.video.ui.chrome.menus.MenuState
import tv.nomercy.player.video.ui.chrome.menus.SETTINGS_MENU_TAG
import tv.nomercy.player.video.ui.tv.TvChromeStrings
import kotlin.test.Test
import kotlin.test.assertEquals

// The bar shows theater and picture-in-picture above a width of 1024.
private val WIDE_WINDOW = Size(1280f, 768f)

@OptIn(ExperimentalTestApi::class)
internal class ChromeControlsMatrixTest : ChromeControlsScene() {
	// --- TAP: a tap outside an open menu dismisses it (57ffc0c9) --------------

	@Test
	fun tap01_pictureTapWithNoMenuPausesAPlayingFilm() =
		runComposeUiTest {
			val player = mount(playing = true)
			settle()

			pressPicture()

			assertEquals(PlayState.PAUSED, player.state().playState)
		}

	@Test
	fun tap02_pictureTapWithNoMenuPlaysAPausedFilm() =
		runComposeUiTest {
			val player = mount(playing = false)
			settle()
			assertEquals(PlayState.PAUSED, player.state().playState)

			pressPicture()

			assertEquals(PlayState.PLAYING, player.state().playState)
		}

	@Test
	fun tap03_pictureTapWithAMenuOpenClosesItAndDoesNotPause() =
		runComposeUiTest {
			val player = mount(playing = true)
			settle()
			pressSettings()
			onNodeWithTag(SETTINGS_MENU_TAG).assertExists()

			pressPicture()

			onNodeWithTag(SETTINGS_MENU_TAG).assertDoesNotExist()
			assertEquals(PlayState.PLAYING, player.state().playState, "the dismissing tap also paused the film")
		}

	@Test
	fun tap04_theTapAfterTheDismissingTapTogglesPlaybackAgain() =
		runComposeUiTest {
			// The detector is keyed on menuOpen: once the pane is gone the same
			// layer must go back to its normal answer.
			val player = mount(playing = true)
			settle()
			pressSettings()
			pressPicture()

			pressPicture()

			assertEquals(PlayState.PAUSED, player.state().playState)
		}

	@Test
	fun tap05_aMenuReopenedAfterADismissIsDismissedAgainWithoutPausing() =
		runComposeUiTest {
			val player = mount(playing = true)
			settle()
			pressSettings()
			pressPicture()
			pressSettings()
			onNodeWithTag(SETTINGS_MENU_TAG).assertExists()

			pressPicture()

			onNodeWithTag(SETTINGS_MENU_TAG).assertDoesNotExist()
			assertEquals(PlayState.PLAYING, player.state().playState)
		}

	@Test
	fun tap06_pausedFilmWithAMenuOpenStaysPausedOnDismiss() =
		runComposeUiTest {
			val player = mount(playing = false)
			settle()
			pressSettings()

			pressPicture()

			onNodeWithTag(SETTINGS_MENU_TAG).assertDoesNotExist()
			assertEquals(PlayState.PAUSED, player.state().playState, "the dismissing tap started the film")
		}

	@Test
	fun fullscreenEnteredOutsideChromeCanBeExitedWithOnePress() =
		runComposeUiTest {
			val strings = TvChromeStrings()
			val player = mount(playing = false, strings = strings)
			val fullscreen = onNodeWithTag(FULLSCREEN_TAG)
			fullscreen.assertContentDescriptionEquals(strings.fullscreen)

			runOnIdle { player.fullscreen(true) }
			settle()
			fullscreen.assertContentDescriptionEquals(strings.exitFullscreen)
			fullscreen.performClick()
			settle()

			assertEquals(FullscreenState.OFF, player.fullscreen())
			fullscreen.assertContentDescriptionEquals(strings.fullscreen)
		}

	@Test
	fun theaterAndPipButtonsCanLeaveTheModesTheyEnter() =
		runSkikoComposeUiTest(size = WIDE_WINDOW) {
			val player = mount(playing = false, buttons = ChromeButtons(theater = true, pictureInPicture = true))
			val theater = onNodeWithTag(THEATER_TAG)
			val pip = onNodeWithTag(PIP_TAG)

			theater.performClick()
			settle()
			assertEquals(TheaterState.ON, player.theater())
			theater.performClick()
			settle()
			assertEquals(TheaterState.OFF, player.theater())

			pip.performClick()
			settle()
			assertEquals(PipState.ON, player.pip())
			pip.performClick()
			settle()
			assertEquals(PipState.OFF, player.pip())
		}

	// The layer alone, with no menu dismiss layer over it, so the tap reaches it.
	private fun ComposeUiTest.mountLayer(
		menuOpen: MutableState<Boolean>,
		menuCalls: MutableList<MenuState>,
	): NMVideoPlayer {
		val player = NMVideoPlayer(RecordingVideoBackend())
		setContent {
			LaunchedEffect(player) {
				player.setup(PlayerConfig())
				player.queue(items())
				player.item("a", autoplay = false)
				player.play()
			}
			val commands =
				rememberVideoCommands(
					player,
					AutoSkipPreference(enabled = false, onChange = {}),
					ClockPreference(showRemaining = false, onChange = {}),
					{ menuCalls += it },
				)
			CompositionLocalProvider(LocalMenuOpen provides menuOpen.value) {
				Box(Modifier.size(200.dp)) {
					PointerClickLayer(ChromeState(playing = true), commands, onActivity = {})
				}
			}
		}
		waitForIdle()
		mainClock.autoAdvance = false
		settle()
		return player
	}

	@Test
	fun tap07_theLayerAloneWithAMenuOpenClosesItAndDoesNotPause() =
		runComposeUiTest {
			val calls = mutableListOf<MenuState>()
			val player = mountLayer(mutableStateOf(true), calls)

			onNodeWithTag(POINTER_CLICK_TAG).performClick()
			settle()

			assertEquals(listOf(MenuState.Hidden), calls)
			assertEquals(PlayState.PLAYING, player.state().playState, "the dismissing tap also paused the film")
		}

	@Test
	fun tap08_theLayerAloneWithNoMenuPausesAndClosesNothing() =
		runComposeUiTest {
			val calls = mutableListOf<MenuState>()
			val player = mountLayer(mutableStateOf(false), calls)

			onNodeWithTag(POINTER_CLICK_TAG).performClick()
			settle()

			assertEquals(emptyList(), calls)
			assertEquals(PlayState.PAUSED, player.state().playState)
		}

	@Test
	fun tap09_theLayerGoesBackToTogglingWhenTheMenuCloses() =
		runComposeUiTest {
			val calls = mutableListOf<MenuState>()
			val open = mutableStateOf(true)
			val player = mountLayer(open, calls)
			onNodeWithTag(POINTER_CLICK_TAG).performClick()
			settle()
			runOnIdle { open.value = false }
			settle()

			onNodeWithTag(POINTER_CLICK_TAG).performClick()
			settle()

			assertEquals(listOf(MenuState.Hidden), calls)
			assertEquals(PlayState.PAUSED, player.state().playState)
		}
}
