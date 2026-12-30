// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.chrome

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import tv.nomercy.player.core.player.CastState
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.video.NMVideoPlayer
import tv.nomercy.player.video.ui.remoteControl
import tv.nomercy.player.video.ui.tv.TV_PROGRESS_TAG
import tv.nomercy.player.video.ui.tv.TvChapterProgressBar
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
internal class KnownInputJvmTest : ChromeControlsScene() {
	// access-and-input/key-release
	@Test
	fun releasingEnterAfterFocusMovesToThePlayerDoesNotTogglePlayback() =
		runComposeUiTest {
			val player = NMVideoPlayer(backend)
			setContent {
				LaunchedEffect(player) {
					player.setup()
					player.queue(items())
					player.play()
				}
				Box(Modifier.focusable().testTag("outside"))
				Box(Modifier.fillMaxSize().testTag("remote").remoteControl(player, autoFocus = false))
			}
			waitForIdle()
			val outside = onNodeWithTag("outside")
			outside.requestFocus()
			outside.assertIsFocused().performKeyInput { keyDown(Key.Enter) }
			val remote = onNodeWithTag("remote")
			remote.requestFocus()
			remote.assertIsFocused().performKeyInput { keyUp(Key.Enter) }
			waitForIdle()
			assertEquals(PlayState.PLAYING, player.state().playState)
			remote.performKeyInput { pressKey(Key.Enter) }
			waitForIdle()
			assertEquals(PlayState.PAUSED, player.state().playState)
		}

	// access-and-input/progress-limit
	@Test
	fun screenReadersGetTheTimeLimitAndProgressWhenDurationArrives() =
		runComposeUiTest {
			val duration = mutableStateOf(0.0)
			setContent {
				Column {
					ChapterProgressBar(ChapterBarState(currentSeconds = 30.0, duration = duration.value))
					TvChapterProgressBar(30.0, duration.value, emptyList())
				}
			}
			val bar = onNodeWithTag(TV_PROGRESS_TAG)
			val progress = SemanticsProperties.ProgressBarRangeInfo
			assertEquals(0f, bar.fetchSemanticsNode().config[progress].current)
			runOnIdle { duration.value = 120.0 }
			waitForIdle()
			onNodeWithTag(CHAPTER_BAR_TAG).assertContentDescriptionEquals("Seek bar, 30 of 120 seconds")
			val announced = bar.fetchSemanticsNode().config[progress]
			assertEquals(0f..1f, announced.range)
			assertEquals(0.25f, announced.current)
		}

	// access-and-input/disabled-slider
	@Test
	fun anUnseekableTimelineAnnouncesItIsDisabledAndTabSkipsIt() =
		runComposeUiTest {
			val player = NMVideoPlayer(backend)
			setContent {
				val commands = VideoChromeCommands(player, rememberCoroutineScope(), {}, {}, {})
				Column {
					Box(Modifier.size(24.dp).testTag("before").focusable())
					ChapterScrubber(ChromeState(durationSeconds = 0.0), commands)
					Box(Modifier.size(24.dp).testTag("after").focusable())
				}
			}
			val before = onNodeWithTag("before")
			before.requestFocus()
			before.assertIsFocused().performKeyInput { pressKey(Key.Tab) }
			waitForIdle()
			onNodeWithTag("after").assertIsFocused()
			onNodeWithTag(SCRUBBER_TAG).assertIsNotEnabled()
		}

	// access-and-input/drag-speech
	@Test
	fun theScrubberAnnouncesTheProposedTimeBeforeRelease() =
		runComposeUiTest {
			mount(playing = false)
			val bar = onNodeWithTag(SCRUBBER_TAG)
			bar.assertContentDescriptionEquals("0:00")
			bar.performTouchInput {
				down(centerLeft)
				moveTo(center)
			}
			settle()
			bar.assertContentDescriptionEquals("1:00")
			assertEquals(emptyList(), backend.seeks)
			bar.performTouchInput { up() }
			settle()
			assertEquals(listOf(60.0), backend.seeks)
		}

	// access-and-input/controls-cast
	@Test
	fun anIdleSenderKeepsPlaybackControlsWhileCasting() =
		runComposeUiTest {
			val player = mount()
			runOnIdle { player.castState(CastState.CONNECTED) }
			settle()
			val play = onNodeWithTag(PLAY_PAUSE_TAG)
			play.assertIsDisplayed()
			mainClock.advanceTimeBy(6000L)
			waitForIdle()
			assertEquals(CastState.CONNECTED, player.castState())
			play.assertIsDisplayed().performClick()
			settle()
			assertEquals(PlayState.PAUSED, player.state().playState)
		}
}
