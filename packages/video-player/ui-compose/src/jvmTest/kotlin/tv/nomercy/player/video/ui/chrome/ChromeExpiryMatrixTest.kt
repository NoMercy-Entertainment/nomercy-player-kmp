// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.chrome

import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runComposeUiTest
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.VolumeChange
import tv.nomercy.player.video.DisplayMessage
import tv.nomercy.player.video.NMVideoPlayer
import tv.nomercy.player.video.VideoEvents
import tv.nomercy.player.video.ui.tv.tvChromeStrings
import kotlin.test.Test

// Regression matrix cells NTC_08..10 (1d298c77): a timed notice really leaves the
// screen, and an identical second one gets its own full window. These mount the
// real rememberChromeMessage, because the expiry is an effect there, not a field.
@OptIn(ExperimentalTestApi::class)
class ChromeExpiryMatrixTest {
	private val strings = tvChromeStrings("en")
	private val volume50: String = strings.volumeMessage.replace("{level}", "50")

	private fun ComposeUiTest.mountShowingTheNotice(): NMVideoPlayer {
		val player = NMVideoPlayer(RecordingVideoBackend())
		setContent {
			BasicText(rememberChromeMessage(player, strings)?.text ?: "", Modifier.testTag(NOTICE_TAG))
		}
		waitForIdle()
		mainClock.autoAdvance = false
		return player
	}

	private fun ComposeUiTest.elapse(ms: Long) {
		mainClock.advanceTimeBy(ms)
		waitForIdle()
	}

	private fun ComposeUiTest.shows(text: String) = onNodeWithTag(NOTICE_TAG).assertTextEquals(text)

	@Test
	fun NTC_08_aTimedNoticeIsGoneAfterItsWindow() =
		runComposeUiTest {
			val player = mountShowingTheNotice()
			runOnIdle { player.emit(CoreEvents.Volume, VolumeChange(50)) }
			elapse(100)
			shows(volume50)

			elapse(1_000)
			shows(volume50)
			elapse(300)

			shows("")
		}

	@Test
	fun NTC_09_anIdenticalSecondNoticeGetsItsOwnFullWindow() =
		runComposeUiTest {
			val player = mountShowingTheNotice()
			runOnIdle { player.emit(CoreEvents.Volume, VolumeChange(50)) }
			elapse(1_000)
			runOnIdle { player.emit(CoreEvents.Volume, VolumeChange(50)) }

			elapse(600)
			shows(volume50)
			elapse(700)

			shows("")
		}

	@Test
	fun NTC_10_aHostNoticeWithADurationGoesAndOneWithoutStays() =
		runComposeUiTest {
			val player = mountShowingTheNotice()
			runOnIdle { player.emit(VideoEvents.DisplayMessage, DisplayMessage("Saved", 2_000.0)) }
			elapse(1_900)
			shows("Saved")
			elapse(200)
			shows("")

			runOnIdle { player.emit(VideoEvents.DisplayMessage, DisplayMessage("Pinned", null)) }
			elapse(60_000)

			shows("Pinned")
		}
}

private const val NOTICE_TAG = "matrix-notice"
