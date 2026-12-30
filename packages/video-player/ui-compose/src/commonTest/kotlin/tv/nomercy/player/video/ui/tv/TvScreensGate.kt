// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.tv

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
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

internal class ScreenTransport : TvChromeCallbacks {
	var playing = false
	var plays = 0
	var advances = 0
	var exits = 0
	var position = 0f

	override fun play() {
		plays++
		playing = true
	}

	override fun pause() {
		playing = false
	}

	override fun togglePlay() {
		playing = !playing
	}

	override fun overrideTime(seconds: Float?) = Unit

	override fun seek(seconds: Float) {
		position = seconds
	}

	override fun restart() = Unit

	override fun next() {
		advances++
	}

	override fun exitPlayer() {
		exits++
	}
}

internal class ScreenFixture {
	val strings = TvChromeStrings()
	val backend = ScreenTransport()
	val controller = TvChromeController(backend, { _, _ -> Cancellable {} })
	val transport = TvTransportState(timeSeconds = 120.0, durationSeconds = 600.0)
	val content =
		TvChromeContent(
			item = TvChromeItem(title = "The Crossing", show = "North", season = 1, episode = 2),
			audioTracks = listOf(TvTrack("main", "English"), TvTrack("dub", "Dutch")),
		)
}

@OptIn(ExperimentalTestApi::class)
abstract class TvScreensGate {
	@Test
	fun removingTheTransportLeavesItsSeparatelyNamedProgressPart() =
		runComposeUiTest {
			val fixture = ScreenFixture()
			val controller = fixture.controller
			val screens = TvScreens(listOf(TvPart.CHAPTER_PROGRESS))
			setContent {
				CompositionLocalProvider(LocalTvScreens provides screens) {
					NMTvPlayerView(controller, fixture.transport, fixture.content, fixture.strings)
				}
			}
			waitForIdle()
			assertFalse(controller.ui.value.preScreenVisible)
			onNodeWithTag(ROOT_TAG).performKeyInput { pressKey(Key.DirectionUp) }
			onNodeWithTag(BOTTOM_BAR_TAG).assertDoesNotExist()
			onNodeWithTag(TV_PROGRESS_TAG).assertExists()
			onNodeWithTag(ROOT_TAG).performKeyInput { pressKey(Key.DirectionRight) }
			assertFalse(controller.ui.value.seekMode)
		}

	@Test
	fun removingAnOpenPanelReturnsFocusToTheStartAction() =
		runComposeUiTest {
			val fixture = ScreenFixture()
			val controller = fixture.controller
			var screens by mutableStateOf(TvScreens())
			setContent {
				CompositionLocalProvider(LocalTvScreens provides screens) {
					NMTvPlayerView(controller, fixture.transport, fixture.content, fixture.strings)
				}
			}
			controller.openDialog(TvDialog.Language)
			val first = fixture.content.audioTracks.first()
			onNodeWithContentDescription(first.label).assertIsFocused()
			screens = TvScreens(TvPart.defaults - TvPart.LANGUAGES)
			onNodeWithContentDescription(fixture.strings.play).assertIsFocused()
			onNodeWithContentDescription(fixture.strings.language).assertDoesNotExist()
			onNodeWithContentDescription(fixture.strings.subtitles).assertDoesNotExist()
		}

	@Test
	fun selectingTheMiddleOfTheChapterBarSeeksToHalfOfTheFilm() =
		runComposeUiTest {
			val fixture = ScreenFixture()
			val controller = fixture.controller
			controller.dismissPreScreen()
			controller.onPlaybackChanged(false)
			setContent { NMTvPlayerView(controller, fixture.transport, fixture.content, fixture.strings) }
			onNodeWithTag(TV_PROGRESS_TAG).performTouchInput { click(center) }
			assertEquals(fixture.transport.durationSeconds.toFloat() / 2, fixture.backend.position, 1f)
		}

	@Test
	fun verticalKeysCancelTheStripAndRestoreFocusWithoutPlaying() =
		runComposeUiTest {
			val fixture = ScreenFixture()
			val controller = fixture.controller
			controller.dismissPreScreen()
			setContent { NMTvPlayerView(controller, fixture.transport, fixture.content, fixture.strings) }
			for (key in listOf(Key.DirectionUp, Key.DirectionDown)) {
				onNodeWithTag(ROOT_TAG).performKeyInput { pressKey(Key.DirectionRight) }
				onNodeWithTag(SEEK_TAG).assertIsFocused().performKeyInput { pressKey(key) }
				waitForIdle()
				assertFalse(controller.ui.value.seekMode)
				onNodeWithContentDescription(fixture.strings.play).assertIsFocused()
			}
		}

	@Test
	fun everySlotCanBeRemovedReplacedOrMovedFromPlainData() =
		runComposeUiTest {
			val names = TvPart.defaults
			assertEquals(14, names.toSet().size)
			var screens by mutableStateOf(TvScreens())
			setContent {
				CompositionLocalProvider(LocalTvScreens provides screens) {
					Column {
						for (name in screens.order) {
							TvSlot(name, Modifier.size(16.dp)) { Box(it.testTag("default-$name")) }
						}
					}
				}
			}
			for (name in names) {
				onNodeWithTag("default-$name").assertExists()
				screens = TvScreens(names - name)
				onNodeWithTag("default-$name").assertDoesNotExist()
				val order = listOf("custom", name) + names
				val draw: @Composable (Modifier) -> Unit = { slot -> Box(slot) }
				val replacements = mapOf("custom" to draw, name to draw)
				screens = TvScreens(order, replacements)
				onNodeWithTag("default-$name").assertDoesNotExist()
				val first = onNodeWithTag("custom").fetchSemanticsNode().boundsInRoot
				val moved = onNodeWithTag(name).fetchSemanticsNode().boundsInRoot
				assertTrue(first.bottom == moved.top)
				screens = TvScreens()
			}
		}

	@Test
	fun aListWithoutACurrentTrackFocusesTheFirstAndReachesTheLast() =
		runComposeUiTest {
			val tracks = ScreenFixture().content.audioTracks
			setContent { TvTrackDialog(tracks, {}, "Audio", "tracks") }
			val first = onNodeWithContentDescription(tracks.first().label)
			first.assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
			onNodeWithContentDescription(tracks.last().label).assertIsFocused()
		}
}
