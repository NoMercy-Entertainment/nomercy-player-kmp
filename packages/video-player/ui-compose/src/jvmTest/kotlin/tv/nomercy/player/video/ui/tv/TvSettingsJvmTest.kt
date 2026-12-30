// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.tv

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import androidx.compose.ui.text.intl.Locale
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.video.NMVideoPlayer
import tv.nomercy.player.video.tv.TvDialog
import tv.nomercy.player.video.ui.chrome.ChromeTestEpisode
import tv.nomercy.player.video.ui.chrome.RecordingVideoBackend
import tv.nomercy.player.video.ui.chrome.menus.menuStrings
import tv.nomercy.player.video.ui.chrome.menus.qualityLabel
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class TvSettingsJvmTest {
	private val player = NMVideoPlayer(RecordingVideoBackend())
	private val labels = menuStrings(Locale.current.toLanguageTag())

	private fun ComposeUiTest.mountSettings(
		dialog: TvDialog = TvDialog.Settings,
		search: (() -> Unit)? = null,
	) {
		setContent {
			val chrome = if (search == null) rememberTvChrome(player) else rememberTvChrome(player, onSearchSubtitles = search)
			LaunchedEffect(player) {
				player.setup(PlayerConfig())
				player.load(ChromeTestEpisode())
				chrome.controller.openDialog(dialog)
			}
			NMTvPlayerView(
				chrome.controller,
				chrome.transport,
				chrome.content,
				TvChromeStrings(),
				player = player,
			)
		}
		waitForIdle()
	}

	private fun ComposeUiTest.press(key: Key) {
		onRoot().performKeyInput { pressKey(key) }
		waitForIdle()
	}

	@Test
	fun anExistingSearchHandlerKeepsTheListOpenAndFocused() =
		runSkikoComposeUiTest(size = Size(1280f, 720f)) {
			var searches = 0
			mountSettings(TvDialog.Subtitle) { searches++ }
			repeat(RecordingVideoBackend.SUBTITLES.size + 1) { press(Key.DirectionDown) }
			press(Key.Enter)
			assertEquals(1, searches)
			onNodeWithContentDescription(TvChromeStrings().searchSubtitles).assertIsFocused()
		}

	@Test
	fun choosingAQualityChangesThePlayerAndItsCheckmark() =
		runSkikoComposeUiTest(size = Size(1280f, 720f)) {
			mountSettings()
			repeat(3) { press(Key.DirectionDown) }
			onNodeWithContentDescription(labels.quality).assertIsFocused()
			press(Key.Enter)
			press(Key.DirectionDown)
			press(Key.Enter)
			val first = RecordingVideoBackend.LEVELS.first()
			assertEquals(first, player.quality())
			onNodeWithContentDescription(TvChromeStrings().language).assertIsFocused()
			repeat(3) { press(Key.DirectionDown) }
			press(Key.Enter)
			onNodeWithContentDescription(qualityLabel(first)).assertIsSelected()
			capture("settingsQuality")
		}

	@Test
	fun audioAndSubtitleChoicesReturnToTheFirstEnabledSetting() =
		runSkikoComposeUiTest(size = Size(1280f, 720f)) {
			mountSettings()
			press(Key.Enter)
			press(Key.DirectionDown)
			press(Key.Enter)
			assertEquals(RecordingVideoBackend.TRACKS.last(), player.audioTrack())
			onNodeWithContentDescription(TvChromeStrings().language).assertIsFocused()
			press(Key.DirectionDown)
			press(Key.Enter)
			capture("settingsSubtitles", TvChromeStrings().offValue)
			press(Key.DirectionDown)
			press(Key.Enter)
			assertEquals(RecordingVideoBackend.SUBTITLES.first(), player.subtitle())
			onNodeWithContentDescription(TvChromeStrings().language).assertIsFocused()
		}

	@Test
	fun theAspectChoiceReachesThePlayer() =
		runSkikoComposeUiTest(size = Size(1280f, 720f)) {
			mountSettings()
			repeat(4) { press(Key.DirectionDown) }
			press(Key.Enter)
			capture("settingsAspect", labels.aspectOriginal)
			press(Key.DirectionDown)
			press(Key.Enter)
			assertEquals(tv.nomercy.player.video.Stretching.Fill, player.aspectRatio())
			onNodeWithContentDescription(TvChromeStrings().language).assertIsFocused()
		}

	@Test
	fun aStyleChangeIsVisibleBeforeLeavingItsChoiceList() =
		runSkikoComposeUiTest(size = Size(1280f, 720f)) {
			mountSettings()
			repeat(2) { press(Key.DirectionDown) }
			onNodeWithContentDescription(labels.subtitleSettings).assertIsFocused()
			press(Key.Enter)
			capture("settingsStyle", labels.subtitleFont)
			press(Key.DirectionDown)
			press(Key.Enter)
			press(Key.DirectionDown)
			press(Key.Enter)
			assertEquals(150, player.subtitleStyle().fontSize)
			onNodeWithContentDescription("150%").assertIsSelected()
			capture("settingsTextSize")
		}
}
