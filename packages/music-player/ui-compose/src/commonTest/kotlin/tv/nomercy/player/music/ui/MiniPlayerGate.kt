// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.music.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import tv.nomercy.player.core.player.RepeatState
import kotlin.test.Test
import kotlin.test.assertEquals

// The row at the bottom of the application.
//
// What is worth asserting on a mini-player is which glyph reached the screen and
// whether pressing it reached the player, because neither can be read off the
// composable — and a control that draws the wrong glyph is one a listener
// presses expecting the opposite of what happens.
@OptIn(ExperimentalTestApi::class)
abstract class MiniPlayerGate {
	private val strings = MusicStrings()

	private class Recording : MusicCommands {
		val calls: MutableList<String> = mutableListOf()
		var lastPlaying: Boolean? = null

		override fun setPlaying(playing: Boolean) {
			calls += "setPlaying"
			lastPlaying = playing
		}

		override fun next() {
			calls += "next"
		}

		override fun previous() {
			calls += "previous"
		}

		override fun seekTo(seconds: Double) {
			calls += "seekTo"
		}

		override fun setVolume(percent: Int) = Unit

		override fun setMuted(muted: Boolean) = Unit

		override fun setShuffled(shuffled: Boolean) = Unit

		override fun setRepeat(repeat: RepeatState) = Unit

		override fun playQueueIndex(index: Int) {
			calls += "playQueueIndex"
		}
	}

	private val commands = Recording()

	private fun ComposeUiTest.render(state: MusicChromeState) {
		setContent { MiniPlayer(state, commands, strings = strings) }
		waitForIdle()
	}

	@Test
	fun aPausedTrackOffersPlay() =
		runComposeUiTest {
			render(MusicChromeState(playing = false))

			onNodeWithContentDescription(strings.play).assertIsDisplayed()
		}

	// picture/pip-audio
	@Test
	fun aPlayingSongOffersExpandAndPauseWithoutAVideoPopout() =
		runComposeUiTest {
			render(MusicChromeState(playing = true, track = MusicTrack(TITLE), queueSize = 1))

			onNodeWithContentDescription(strings.expand).assertIsDisplayed()
			onNodeWithContentDescription(strings.pause).assertIsDisplayed()
			onAllNodes(hasClickAction()).assertCountEquals(2)
		}

	@Test
	fun pressingItAsksForTheOppositeOfWhatIsOnScreen() =
		runComposeUiTest {
			// Explicit rather than a toggle. State that changed underneath must not
			// invert what the listener meant by pressing what they could see.
			render(MusicChromeState(playing = false))

			onNodeWithTag(PLAY_PAUSE_TAG).performClick()

			assertEquals(listOf("setPlaying"), commands.calls)
			assertEquals(true, commands.lastPlaying)
		}

	// picture/audio-poster
	@Test
	fun theCoverStaysVisibleFromPlayThroughPauseAndResume() =
		runComposeUiTest {
			val cover = "https://example.com/cover.jpg"
			val track = MusicTrack(title = TITLE, artist = ARTIST, artworkUrl = cover)
			val state = mutableStateOf(MusicChromeState(track = track, durationSeconds = LENGTH))
			setContent {
				MiniPlayer(state.value, commands, strings = strings, artwork = { current ->
					current.track?.artworkUrl?.let { url ->
						Box(Modifier.fillMaxSize().background(Color.Blue).testTag(url))
					}
				})
			}

			onNodeWithText(TITLE).assertExists()
			onNodeWithText(ARTIST).assertExists()
			onNodeWithTag(cover, useUnmergedTree = true).assertIsDisplayed()
			for ((playing, time) in listOf(true to 0.0, false to HALFWAY, true to (LENGTH - 1))) {
				runOnIdle { state.value = state.value.copy(playing = playing, timeSeconds = time) }
				onNodeWithContentDescription(if (playing) strings.pause else strings.play).assertIsDisplayed()
				onNodeWithTag(cover, useUnmergedTree = true).assertIsDisplayed()
			}
		}

	// queue/remove-title
	@Test
	fun clearingTheTrackRemovesItsTitleAndArtist() =
		runComposeUiTest {
			val state = mutableStateOf(MusicChromeState(track = MusicTrack(title = TITLE, artist = ARTIST)))
			setContent { MiniPlayer(state.value, commands, strings = strings) }
			onNodeWithText(TITLE).assertIsDisplayed()
			onNodeWithText(ARTIST).assertIsDisplayed()

			runOnIdle { state.value = MusicChromeState() }

			onNodeWithText(TITLE).assertDoesNotExist()
			onNodeWithText(strings.nothingPlaying).assertIsDisplayed()
			onNodeWithTag(ARTIST_TAG).assertDoesNotExist()
		}

	@Test
	fun andLeavesTheSecondLineOffATrackWithNoArtist() {
		// Blank rather than absent, which is what a server sends for a track
		// nobody tagged. The row drew nothing at all when there was no track,
		// and drew an empty line here: the same gap, from the other direction.
		runComposeUiTest {
			render(MusicChromeState(track = MusicTrack(title = TITLE, artist = "  ")))

			onNodeWithText(TITLE).assertExists()
			onNodeWithTag(ARTIST_TAG).assertDoesNotExist()
		}
	}

	@Test
	fun aSkipButtonAppearsOnlyWhenThereIsSomewhereToSkipTo() =
		runComposeUiTest {
			render(MusicChromeState(queueSize = 2, queueIndex = 1))

			onNodeWithContentDescription(strings.next).assertDoesNotExist()
			onNodeWithContentDescription(strings.previous).assertIsDisplayed()
		}

	@Test
	fun andBothAppearInTheMiddleOfAQueue() =
		runComposeUiTest {
			render(MusicChromeState(queueSize = 3, queueIndex = 1))

			onNodeWithContentDescription(strings.next).assertIsDisplayed()
			onNodeWithContentDescription(strings.previous).assertIsDisplayed()
		}

	@Test
	fun skippingReachesThePlayer() =
		runComposeUiTest {
			render(MusicChromeState(queueSize = 3, queueIndex = 1))

			onNodeWithTag(NEXT_TAG).performClick()
			onNodeWithTag(PREVIOUS_TAG).performClick()

			assertEquals(listOf("next", "previous"), commands.calls)
		}

	@Test
	fun theProgressLineIsDrawnAgainstTheLengthOfTheTrack() =
		runComposeUiTest {
			render(MusicChromeState(timeSeconds = HALFWAY, durationSeconds = LENGTH))

			onNodeWithTag(PROGRESS_TAG).assertExists()
		}
}

private const val TITLE = "Neon Sky"
private const val ARTIST = "The Long Winter"
private const val HALFWAY = 60.0
private const val LENGTH = 120.0
