// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.chrome

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.intl.Locale
import tv.nomercy.player.core.events.SubtitleStyle
import tv.nomercy.player.video.ui.chrome.menus.ROW_SUBTITLE_RESET
import tv.nomercy.player.video.ui.chrome.menus.ROW_SUBTITLE_SETTING
import tv.nomercy.player.video.ui.chrome.menus.ROW_SUBTITLE_SETTINGS
import tv.nomercy.player.video.ui.chrome.menus.SubtitleSetting
import tv.nomercy.player.video.ui.chrome.menus.menuStrings
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
internal class KnownCaptionControlsJvmTest : ChromeControlsScene() {
	// subtitles/checked
	@Test
	fun theCaptionButtonTellsAScreenReaderWhenCaptionsAreOnAndOff() =
		runComposeUiTest {
			val player = mount()
			settle()
			val button = onNodeWithTag(SUBTITLES_TAG)
			val states =
				listOf(null, backend.subtitleTracks().single(), null).map { track ->
					player.subtitle(track)
					settle()
					assertEquals(track, player.subtitle())
					val semantics = button.fetchSemanticsNode().config
					semantics.getOrElseNullable(SemanticsProperties.ToggleableState) { null }
				}
			assertEquals(listOf(ToggleableState.Off, ToggleableState.On, ToggleableState.Off), states)
		}

	// subtitles/reset-style
	@Test
	fun pressingResetRestoresTheEntireDefaultStyle() =
		runComposeUiTest {
			val player = mount()
			val changed =
				SubtitleSetting.entries.fold(SubtitleStyle()) { style, setting ->
					val other = setting.choices().first { choice -> setting.applied(style, choice) != style }
					setting.applied(style, other)
				}
			player.subtitleStyle(changed)
			openCaptionSettings()
			assertEquals(changed, player.subtitleStyle())
			onNodeWithTag(ROW_SUBTITLE_RESET).performScrollTo().performClick()
			settle()
			assertEquals(SubtitleStyle(), player.subtitleStyle())
		}

	// subtitles/setting-labels
	@Test
	fun eachCaptionSettingAnnouncesItsOwnLabel() =
		runComposeUiTest {
			mount()
			openCaptionSettings()
			val strings = menuStrings(Locale.current.toLanguageTag())
			val labels =
				with(strings) {
					mapOf(
						SubtitleSetting.Font to subtitleFont,
						SubtitleSetting.TextSize to subtitleTextSize,
						SubtitleSetting.TextColor to subtitleTextColor,
						SubtitleSetting.TextOpacity to subtitleTextOpacity,
						SubtitleSetting.EdgeStyle to subtitleEdgeStyle,
						SubtitleSetting.BackgroundColor to subtitleBackgroundColor,
						SubtitleSetting.BackgroundOpacity to subtitleBackgroundOpacity,
						SubtitleSetting.AreaColor to subtitleAreaColor,
						SubtitleSetting.AreaOpacity to subtitleAreaOpacity,
					)
				}
			assertEquals(SubtitleSetting.entries.size, labels.values.toSet().size)
			for (setting in SubtitleSetting.entries) {
				onNodeWithTag("$ROW_SUBTITLE_SETTING${setting.property}")
					.performScrollTo()
					.assertContentDescriptionEquals(labels.getValue(setting))
			}
		}

	private fun ComposeUiTest.openCaptionSettings() {
		settle()
		pressSettings()
		onNodeWithTag(ROW_SUBTITLE_SETTINGS).performScrollTo().performClick()
		settle()
	}
}
