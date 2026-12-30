// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.chrome

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import kotlinx.coroutines.runBlocking
import tv.nomercy.player.core.controllers.InMemoryStorage
import tv.nomercy.player.core.format.formatSeconds
import tv.nomercy.player.video.FullscreenState
import tv.nomercy.player.video.NMVideoPlayer
import tv.nomercy.player.video.PipState
import tv.nomercy.player.video.VideoEvents
import tv.nomercy.player.video.ui.tv.TvChromeStrings
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class RestControlsJvmTest {
	private val player = NMVideoPlayer(RecordingVideoBackend(), storage = InMemoryStorage())
	private val supported = mutableStateOf(true)

	private fun controls(check: ComposeUiTest.() -> Unit) =
		runComposeUiTest {
			try {
				setContent {
					val commands = VideoChromeCommands(player, rememberCoroutineScope(), {}, {}, {})
					val current = rememberChromeState(player)
					val state = current.copy(timeSeconds = ELAPSED, durationSeconds = LENGTH, showRemaining = false)
					val priority = listOf(ChromeControl.PIP) + (CHROME_PRIORITY - ChromeControl.PIP)
					val buttons = ChromeButtons(pictureInPicture = supported.value)
					TransportBar(state, commands, TvChromeStrings(), buttons = buttons, priority = priority)
				}
				waitForIdle()
				check()
			} finally {
				runBlocking { player.dispose() }
			}
		}

	private fun SemanticsNodeInteraction.centerY(): Float = fetchSemanticsNode().boundsInRoot.center.y

	// picture/control-alignment
	@Test
	fun bothClocksShareTheVerticalCenterOfTheTransportIcons() =
		controls {
			val play = onNodeWithTag(PLAY_PAUSE_TAG).centerY()
			val expand = onNodeWithTag(FULLSCREEN_TAG).centerY()
			assertEquals(play, expand, 1f)
			for (seconds in listOf(ELAPSED, LENGTH)) {
				assertEquals(play, onNodeWithText(formatSeconds(seconds)).centerY(), 1f)
			}
		}

	// picture/fullscreen
	@Test
	fun theFullscreenButtonFollowsHostEntryAndExit() =
		controls {
			runOnIdle { player.fullscreen(true) }
			onNodeWithTag(FULLSCREEN_TAG).performClick()
			runOnIdle { assertEquals(FullscreenState.OFF, player.fullscreen()) }
			onNodeWithTag(FULLSCREEN_TAG).performClick()
			runOnIdle { assertEquals(FullscreenState.ON, player.fullscreen()) }
			runOnIdle { player.fullscreen(false) }
			onNodeWithTag(FULLSCREEN_TAG).performClick()
			runOnIdle { assertEquals(FullscreenState.ON, player.fullscreen()) }
		}

	// picture/pip-external
	@Test
	fun closingTheFloatingWindowOutsideThePlayerLetsTheButtonReopenIt() =
		controls {
			onNodeWithTag(PIP_TAG).performClick()
			runOnIdle { assertEquals(PipState.ON, player.pip()) }
			runOnIdle { player.pip(false) }
			onNodeWithTag(PIP_TAG).performClick()
			runOnIdle { assertEquals(PipState.ON, player.pip()) }
		}

	// picture/pip-support
	@Test
	fun anUnsupportedItemLosesThePopoutButtonWithoutLosingPlaybackControls() =
		controls {
			onNodeWithTag(PIP_TAG).assertIsDisplayed()
			runOnIdle { supported.value = false }
			onNodeWithTag(PIP_TAG).assertDoesNotExist()
			onNodeWithTag(PLAY_PAUSE_TAG).assertIsDisplayed()
		}

	// picture/fullscreen-denied
	@Test
	fun afterTheHostDeclinesFullscreenTheViewerCanTryAgain() =
		controls {
			val changes = mutableListOf<Boolean>()
			val refusal =
				player.on(VideoEvents.Fullscreen) { change ->
					changes += change.active
					if (change.active) player.fullscreen(false)
				}
			onNodeWithTag(FULLSCREEN_TAG).performClick()
			runOnIdle {
				assertEquals(listOf(true, false), changes)
				assertEquals(FullscreenState.OFF, player.fullscreen())
				refusal.dispose()
			}
			onNodeWithTag(FULLSCREEN_TAG).performClick()
			runOnIdle { assertEquals(FullscreenState.ON, player.fullscreen()) }
		}

	// picture/pip-policy
	@Test
	fun aHostThatRejectsFloatingVideoKeepsTheNormalPlayerUsable() =
		controls {
			val modes = mutableListOf<Boolean>()
			player.on(VideoEvents.Pip) { change ->
				modes += change.active
				if (change.active) player.pip(false)
			}
			onNodeWithTag(PIP_TAG).performClick()
			runOnIdle {
				assertEquals(listOf(true, false), modes)
				assertEquals(PipState.OFF, player.pip())
				assertEquals(FullscreenState.OFF, player.fullscreen())
			}
			onNodeWithTag(PLAY_PAUSE_TAG).assertIsDisplayed()
			onNodeWithTag(FULLSCREEN_TAG).performClick()
			runOnIdle { assertEquals(FullscreenState.ON, player.fullscreen()) }
		}

	// picture/poster-handoff
	@Test
	fun thePosterLeavesTheScreenWhenTheMovieAdvances() =
		runComposeUiTest {
			val state = mutableStateOf(ChromeState(durationSeconds = LENGTH))
			val slots = ChromeSlots(backdrop = { _, _ -> Box(Modifier.fillMaxSize().testTag(POSTER)) })
			try {
				setContent {
					val commands = VideoChromeCommands(player, rememberCoroutineScope(), {}, {}, {})
					ChromeBackdropSlot(slots, state.value, commands)
				}
				onNodeWithTag(POSTER).assertIsDisplayed()
				runOnIdle { state.value = state.value.copy(playing = true, timeSeconds = 0.5) }
				onNodeWithTag(POSTER).assertDoesNotExist()
			} finally {
				runBlocking { player.dispose() }
			}
		}

	private companion object {
		const val ELAPSED = 33.0
		const val LENGTH = 145.0
		const val POSTER = "poster"
	}
}
