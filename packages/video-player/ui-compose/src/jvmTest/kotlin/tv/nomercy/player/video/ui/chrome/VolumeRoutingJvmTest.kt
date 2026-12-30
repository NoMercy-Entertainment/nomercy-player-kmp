// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.chrome

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.percentOffset
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runComposeUiTest
import tv.nomercy.player.video.ui.chrome.menus.RecordingMenuCommands
import tv.nomercy.player.video.ui.tv.TvChromeStrings
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class VolumeRoutingJvmTest {
	// controls-1/volume-scale-0-100
	@Test
	fun tappingTheTopOfTheVolumeSliderSendsOneHundredPercent() =
		runComposeUiTest {
			val levels = mutableListOf<Int>()
			val commands =
				object : RecordingMenuCommands() {
					override fun setVolume(percent: Int) {
						levels += percent
					}
				}
			val state = ChromeState(timeSeconds = 0.0, durationSeconds = 0.0)
			val strings = TvChromeStrings()
			val spec = volumeSpecFor(state, strings, VolumeSliderMode.Vertical, 480)
			setContent { VolumeControl(state, commands, spec) }
			onNodeWithContentDescription(spec.label).performClick()
			onNodeWithTag(VOLUME_TRACK_TAG).performTouchInput { click(percentOffset(0.5f, 0f)) }
			waitForIdle()
			assertEquals(listOf(100), levels)
		}
}
