// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.tv

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.dp
import tv.nomercy.player.video.tv.Cancellable
import tv.nomercy.player.video.tv.TvChromeCallbacks
import tv.nomercy.player.video.tv.TvChromeContent
import tv.nomercy.player.video.tv.TvChromeController
import tv.nomercy.player.video.tv.TvChromeItem
import tv.nomercy.player.video.tv.TvDialog
import tv.nomercy.player.video.tv.TvTrack
import tv.nomercy.player.video.tv.TvTransportState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class RemoteKeysJvmTest {
	private val actions = mutableListOf<String>()
	private val strings = TvChromeStrings()
	private val transport =
		object : TvChromeCallbacks {
			override fun play() = actions.plusAssign("play")

			override fun pause() = actions.plusAssign("pause")

			override fun togglePlay() = actions.plusAssign("toggle")

			override fun seek(seconds: Float) = actions.plusAssign("seek $seconds")

			override fun overrideTime(seconds: Float?) = Unit

			override fun restart() = actions.plusAssign("restart")

			override fun next() = actions.plusAssign("next")

			override fun exitPlayer() = actions.plusAssign("exit")
		}

	private fun ComposeUiTest.openPlayer(opening: Boolean): TvChromeController {
		val controller =
			TvChromeController(
				callbacks = transport,
				scheduler = { _, _ -> Cancellable {} },
				playing = !opening,
				startOnPreScreen = opening,
			)
		setContent {
			NMTvPlayerView(
				controller = controller,
				transport = TvTransportState(isPlaying = !opening, timeSeconds = 60.0, durationSeconds = 300.0),
				content =
					TvChromeContent(
						item = TvChromeItem(title = "Short film"),
						subtitleTracks = listOf(TvTrack("en", "English")),
					),
				strings = strings,
			)
		}
		waitForIdle()
		return controller
	}

	// controls-1/enter-on-prescreen-button
	@Test
	fun enterRestartsTheFilmWithoutTogglingPlayback() =
		runComposeUiTest {
			val controller = openPlayer(opening = true)
			val restart = onNodeWithContentDescription(strings.restart)
			restart.requestFocus()
			restart.performKeyInput { pressKey(Key.Enter) }
			waitForIdle()
			assertEquals(listOf("restart"), actions)
			assertFalse(controller.ui.value.preScreenVisible)
		}

	// controls-1/tv-keys-act-on-press
	@Test
	fun aFocusedButtonActsOnPressAndOnlyOnce() =
		runComposeUiTest {
			openPlayer(opening = true)
			val root = onNodeWithTag(ROOT_TAG)
			onNodeWithContentDescription(strings.play).requestFocus()
			root.performKeyInput { keyDown(Key.DirectionCenter) }
			waitForIdle()
			val whileHeld = actions.toList()
			root.performKeyInput { keyUp(Key.DirectionCenter) }
			waitForIdle()
			assertEquals(listOf("play"), whileHeld)
			assertEquals(whileHeld, actions)
		}

	// access-and-input/dialog-focus
	@Test
	fun tabAndReverseTabWrapInsideTheAudioDialog() =
		runComposeUiTest {
			val first = TvTrack("one", "Original", isCurrent = true)
			val last = TvTrack("two", "Commentary")
			setContent {
				Box(Modifier.size(24.dp).focusable())
				TvTrackDialog(listOf(first, last), onSelect = {}, title = strings.language, tag = AUDIO_TAG)
				Box(Modifier.size(24.dp).focusable())
			}
			waitForIdle()
			val original = onNodeWithContentDescription(first.label)
			val commentary = onNodeWithContentDescription(last.label)
			original.assertIsFocused().performKeyInput { pressKey(Key.Tab) }
			waitForIdle()
			commentary.assertIsFocused().performKeyInput { pressKey(Key.Tab) }
			waitForIdle()
			val wrappedForward = original.fetchSemanticsNode().config[SemanticsProperties.Focused]
			original.requestFocus()
			original.performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Tab) } }
			waitForIdle()
			val wrappedBack = commentary.fetchSemanticsNode().config[SemanticsProperties.Focused]
			assertEquals(true to true, wrappedForward to wrappedBack)
		}

	// access-and-input/range-keys
	@Test
	fun aRightArrowMovesOnlyThePreviewUntilTheViewerConfirms() =
		runComposeUiTest {
			val controller = openPlayer(opening = false)
			press(Key.DirectionRight)
			assertTrue(controller.ui.value.seekMode)
			val strip = onNodeWithTag(SEEK_TAG)
			strip.assertContentDescriptionEquals("1:00")
			strip.performKeyInput { pressKey(Key.DirectionRight) }
			waitForIdle()
			strip.assertContentDescriptionEquals("1:10")
			assertEquals(listOf("pause"), actions)
			strip.performKeyInput { pressKey(Key.Enter) }
			waitForIdle()
			assertEquals(listOf("pause", "seek 70.0", "play"), actions)
		}

	private fun ComposeUiTest.press(key: Key) {
		val root = onNodeWithTag(ROOT_TAG)
		root.requestFocus()
		root.performKeyInput { pressKey(key) }
		waitForIdle()
	}

	// system-setup/legacy-key-handling
	@Test
	fun arrowsAndSelectActOnceAndBackClosesOneLayerAtATime() =
		runComposeUiTest {
			val controller = openPlayer(opening = false)
			for (arrow in listOf(Key.DirectionUp, Key.DirectionDown)) {
				press(arrow)
				assertTrue(controller.ui.value.controlsVisible)
				press(Key.Escape)
				assertFalse(controller.ui.value.controlsVisible)
				assertFalse(controller.ui.value.preScreenVisible)
			}
			for (arrow in listOf(Key.DirectionLeft, Key.DirectionRight)) {
				press(arrow)
				assertTrue(controller.ui.value.seekMode)
				onNodeWithTag(SEEK_TAG).performKeyInput { pressKey(Key.Back) }
				waitForIdle()
				assertFalse(controller.ui.value.seekMode)
				press(Key.Escape)
			}
			press(Key.DirectionCenter)
			val expected = listOf("pause", "play", "pause", "play", "toggle")
			assertEquals(expected, actions)
			runOnIdle { controller.openDialog(TvDialog.Subtitle) }
			onNodeWithTag(SUBTITLE_TAG).assertExists()
			press(Key.Escape)
			assertEquals(TvDialog.None, controller.ui.value.dialog)
			assertTrue(controller.ui.value.preScreenVisible)
			assertEquals(expected, actions)
			press(Key.Escape)
			assertEquals(expected + "exit", actions)
		}
}
