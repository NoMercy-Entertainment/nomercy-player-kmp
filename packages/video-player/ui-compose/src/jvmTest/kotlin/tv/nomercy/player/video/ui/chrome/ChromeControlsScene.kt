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
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.percentOffset
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import tv.nomercy.player.core.device.FormFactor
import tv.nomercy.player.core.media.Chapter
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.video.NMVideoPlayer
import tv.nomercy.player.video.ui.tv.TvChromeStrings
import java.awt.Canvas
import java.awt.KeyboardFocusManager
import java.awt.event.KeyEvent

@OptIn(ExperimentalTestApi::class)
internal abstract class ChromeControlsScene {
	protected fun items(): List<ChromeTestItem> = listOf(ChromeTestItem("a"), ChromeTestItem("b"), ChromeTestItem("c"))

	// Desktop chrome over a player that is PLAYING on the middle item of three,
	// with an opening chapter at zero, so a skip offer is on the table.
	protected val autoSkipOn = mutableStateOf(false)
	protected val backend = RecordingVideoBackend()

	protected fun ComposeUiTest.mount(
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

	protected fun ComposeUiTest.windowKey(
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

	protected fun ComposeUiTest.settle() {
		mainClock.advanceTimeBy(SETTLE_MS)
		waitForIdle()
	}

	protected fun ComposeUiTest.pressPicture() {
		// Off center: a paused film draws the center play button over the middle.
		onNodeWithTag(POINTER_CLICK_TAG).performMouseInput { click(percentOffset(0.3f, 0.3f)) }
		settle()
	}

	protected fun ComposeUiTest.pressSettings() {
		onNodeWithTag(SETTINGS_TAG).performClick()
		settle()
	}
}

private const val SETTLE_MS = 500L
