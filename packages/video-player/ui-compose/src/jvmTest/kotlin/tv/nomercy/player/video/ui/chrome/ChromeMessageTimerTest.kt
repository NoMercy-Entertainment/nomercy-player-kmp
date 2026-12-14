// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.chrome

import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import tv.nomercy.player.video.DisplayMessage
import tv.nomercy.player.video.NMVideoPlayer
import tv.nomercy.player.video.VideoEvents
import tv.nomercy.player.video.ui.tv.tvChromeStrings
import kotlin.test.Test

@OptIn(ExperimentalTestApi::class)
class ChromeMessageTimerTest {
    private val notice = "Saved"

    @Test
    fun theSameHostNoticeGetsItsFullWindowAgain() =
        runComposeUiTest {
            mainClock.autoAdvance = false
            val player = NMVideoPlayer(RecordingVideoBackend())
            setContent {
                BasicText(rememberChromeMessage(player, tvChromeStrings("en"))?.text ?: "No notice")
            }
            waitForIdle()

            runOnIdle { player.emit(VideoEvents.DisplayMessage, DisplayMessage(notice, 1_000.0)) }
            mainClock.advanceTimeByFrame()
            onNodeWithText(notice).assertIsDisplayed()
            mainClock.advanceTimeBy(600)

            runOnIdle { player.emit(VideoEvents.DisplayMessage, DisplayMessage(notice, 1_000.0)) }
            mainClock.advanceTimeByFrame()
            mainClock.advanceTimeBy(500)

            onNodeWithText(notice).assertIsDisplayed()
        }
}
