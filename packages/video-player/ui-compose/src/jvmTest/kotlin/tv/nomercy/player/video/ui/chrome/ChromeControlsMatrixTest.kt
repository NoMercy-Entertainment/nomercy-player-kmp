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
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.percentOffset
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import tv.nomercy.player.core.device.FormFactor
import tv.nomercy.player.core.media.Chapter
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.video.FullscreenState
import tv.nomercy.player.video.NMVideoPlayer
import tv.nomercy.player.video.PipState
import tv.nomercy.player.video.TheaterState
import tv.nomercy.player.video.ui.chrome.menus.MenuState
import tv.nomercy.player.video.ui.chrome.menus.SETTINGS_MENU_TAG
import tv.nomercy.player.video.ui.tv.FluentIcons
import tv.nomercy.player.video.ui.tv.PlayerFocusStyle
import tv.nomercy.player.video.ui.tv.PlayerIconButton
import tv.nomercy.player.video.ui.tv.TvChromeStrings
import tv.nomercy.player.video.ui.tv.TvIconButton
import kotlin.test.Test
import kotlin.test.assertEquals

// The chrome's pointer layer, menu triggers, skip prompt and focus hand-back,
// on the real VideoChrome over a real player: tests on the pieces missed two bugs.
@OptIn(ExperimentalTestApi::class)
class ChromeControlsMatrixTest {
	private fun items(): List<ChromeTestItem> = listOf(ChromeTestItem("a"), ChromeTestItem("b"), ChromeTestItem("c"))

	// Desktop chrome over a player that is PLAYING on the middle item of three,
	// with an opening chapter at zero, so a skip offer is on the table.
	private val autoSkipOn = mutableStateOf(false)
	private val backend = RecordingVideoBackend()

	private fun ComposeUiTest.mount(
		playing: Boolean = true,
		autoSkip: Boolean = false,
		chapters: List<Chapter> = listOf(Chapter(0.0, "Opening"), Chapter(90.0, "Episode")),
		buttons: ChromeButtons = ChromeButtons(subtitles = true, audio = true, seekBack = true),
		strings: TvChromeStrings = TvChromeStrings(),
	): NMVideoPlayer {
		autoSkipOn.value = autoSkip
		val player = NMVideoPlayer(backend)
		setContent {
			LaunchedEffect(player) {
				player.setup(PlayerConfig())
				player.queue(items())
				player.item("b", autoplay = false)
				player.chapters(chapters)
				player.play()
				if (!playing) player.pause()
			}
			VideoChrome(
				player,
				FormFactor.Desktop,
				strings = strings,
				buttons = buttons,
				autoSkip = AutoSkipPreference(enabled = autoSkipOn.value, onChange = {}),
			)
		}
		waitForIdle()
		mainClock.autoAdvance = false
		return player
	}

	private fun ComposeUiTest.settle() {
		mainClock.advanceTimeBy(SETTLE_MS)
		waitForIdle()
	}

	private fun ComposeUiTest.pressPicture() {
		// Off center: a paused film draws the center play button over the middle.
		onNodeWithTag(POINTER_CLICK_TAG).performMouseInput { click(percentOffset(0.3f, 0.3f)) }
		settle()
	}

	private fun ComposeUiTest.pressSettings() {
		onNodeWithTag(SETTINGS_TAG).performClick()
		settle()
	}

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
		runComposeUiTest {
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

	// --- TRG: pressing an open menu trigger closes its pane (e6b1d285) --------

	@Test
	fun trigger01_pressingTheTriggerOpensThePane() =
		runComposeUiTest {
			mount()
			settle()

			pressSettings()

			onNodeWithTag(SETTINGS_MENU_TAG).assertExists()
		}

	@Test
	fun trigger02_pressingTheTriggerAgainClosesThePane() =
		runComposeUiTest {
			mount()
			settle()
			pressSettings()

			pressSettings()

			onNodeWithTag(SETTINGS_MENU_TAG).assertDoesNotExist()
		}

	@Test
	fun trigger03_openCloseOpenLeavesThePaneOpen() =
		runComposeUiTest {
			mount()
			settle()

			pressSettings()
			onNodeWithTag(SETTINGS_MENU_TAG).assertExists()
			pressSettings()
			onNodeWithTag(SETTINGS_MENU_TAG).assertDoesNotExist()
			pressSettings()

			onNodeWithTag(SETTINGS_MENU_TAG).assertExists()
		}

	@Test
	fun trigger04_closingByTriggerDoesNotToggleTheFilm() =
		runComposeUiTest {
			val player = mount(playing = true)
			settle()
			pressSettings()

			pressSettings()

			onNodeWithTag(SETTINGS_MENU_TAG).assertDoesNotExist()
			assertEquals(PlayState.PLAYING, player.state().playState)
		}

	private fun ComposeUiTest.pressTrigger(tag: String) {
		onNodeWithTag(tag).performClick()
		settle()
	}

	@Test
	fun trigger05_theSubtitlesTriggerOpensThenClosesItsPane() =
		runComposeUiTest {
			mount()
			settle()

			pressTrigger(SUBTITLES_TAG)
			onNodeWithTag(SETTINGS_MENU_TAG).assertExists()
			pressTrigger(SUBTITLES_TAG)

			onNodeWithTag(SETTINGS_MENU_TAG).assertDoesNotExist()
		}

	@Test
	fun trigger06_theAudioTriggerOpensThenClosesItsPane() =
		runComposeUiTest {
			mount()
			settle()

			pressTrigger(AUDIO_TAG)
			onNodeWithTag(SETTINGS_MENU_TAG).assertExists()
			pressTrigger(AUDIO_TAG)

			onNodeWithTag(SETTINGS_MENU_TAG).assertDoesNotExist()
		}

	@Test
	fun trigger07_aTriggerClosedByTheOtherTriggerOpensTheOtherPane() =
		runComposeUiTest {
			val player = mount(playing = true)
			settle()
			pressTrigger(SUBTITLES_TAG)

			pressTrigger(AUDIO_TAG)

			onNodeWithTag(SETTINGS_MENU_TAG).assertExists()
			assertEquals(PlayState.PLAYING, player.state().playState)
		}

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

	// --- SPC: Space stays the player's after a pointer press (da9a5cba) -------

	@Test
	fun space01_aPointerPressOnPlayPauseDoesNotLeaveItFocused() =
		runComposeUiTest {
			mount(playing = true)
			settle()

			onNodeWithTag(PLAY_PAUSE_TAG).performClick()
			settle()

			onNodeWithTag(PLAY_PAUSE_TAG).assertIsNotFocused()
		}

	@Test
	fun space02_aPointerPressOnPlayPauseStillTogglesThePlayerOnce() =
		runComposeUiTest {
			val player = mount(playing = true)
			settle()

			onNodeWithTag(PLAY_PAUSE_TAG).performClick()
			settle()

			assertEquals(PlayState.PAUSED, player.state().playState)
		}

	@Test
	fun space03_aPointerPressOnTheSettingsTriggerDoesNotLeaveItFocused() =
		runComposeUiTest {
			mount()
			settle()

			// A real mouse press: it is the one that moves focus onto the node.
			onNodeWithTag(SETTINGS_TAG).performMouseInput { click() }
			settle()

			onNodeWithTag(SETTINGS_MENU_TAG).assertExists()
			onNodeWithTag(SETTINGS_TAG).assertIsNotFocused()
		}

	@Test
	fun space08_spaceAfterAPointerPressReachesThePlayerNotTheLastButton() =
		runComposeUiTest {
			// Seek back is the probe: a Space that lands on it seeks again.
			mount(playing = true)
			settle()
			onNodeWithTag(SEEK_BACK_TAG).performMouseInput { click() }
			settle()
			val seeks: Int = backend.seeks.size

			onRoot().performKeyInput { pressKey(Key.Spacebar) }
			settle()

			assertEquals(seeks, backend.seeks.size, "Space re-pressed the button the pointer used")
		}

	@Test
	fun space06_theTelevisionButtonKeepsTheFocusAfterAPress() =
		runComposeUiTest {
			var presses = 0
			setContent {
				Box(Modifier.size(100.dp)) {
					TvIconButton(
						icon = FluentIcons.BigPlay,
						description = "press",
						onClick = { presses++ },
						modifier = Modifier.size(48.dp).testTag(BUTTON_TAG),
					)
				}
			}
			waitForIdle()
			onNodeWithTag(BUTTON_TAG).requestFocus()

			onNodeWithTag(BUTTON_TAG).performClick()

			assertEquals(1, presses)
			onNodeWithTag(BUTTON_TAG).assertIsFocused()
		}

	private fun ComposeUiTest.mountButton(style: PlayerFocusStyle): () -> Int {
		var presses = 0
		setContent {
			Box(Modifier.size(100.dp)) {
				PlayerIconButton(
					icon = FluentIcons.BigPlay,
					description = "press",
					onClick = { presses++ },
					focusStyle = style,
					modifier = Modifier.size(48.dp).testTag(BUTTON_TAG),
				)
			}
		}
		waitForIdle()
		return { presses }
	}

	@Test
	fun space04_aTelevisionPressKeepsTheFocusWhereItWas() =
		runComposeUiTest {
			val presses = mountButton(PlayerFocusStyle.Filled)
			onNodeWithTag(BUTTON_TAG).requestFocus()

			onNodeWithTag(BUTTON_TAG).performClick()

			assertEquals(1, presses())
			onNodeWithTag(BUTTON_TAG).assertIsFocused()
		}

	@Test
	fun space05_aDesktopPressGivesTheFocusBack() =
		runComposeUiTest {
			val presses = mountButton(PlayerFocusStyle.Outline)
			onNodeWithTag(BUTTON_TAG).requestFocus()

			onNodeWithTag(BUTTON_TAG).performClick()

			assertEquals(1, presses())
			onNodeWithTag(BUTTON_TAG).assertIsNotFocused()
		}
}

private const val SETTLE_MS = 500L
private const val BUTTON_TAG = "matrix-button"
