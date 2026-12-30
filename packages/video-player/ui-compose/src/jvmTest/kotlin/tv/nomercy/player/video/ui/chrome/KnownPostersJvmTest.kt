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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runComposeUiTest
import tv.nomercy.player.core.device.FormFactor
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.core.ports.BackendEvents
import tv.nomercy.player.video.NMVideoPlayer
import tv.nomercy.player.video.item.VideoPlaylistItem
import tv.nomercy.player.video.item.WatchProgress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

@OptIn(ExperimentalTestApi::class)
internal class KnownPostersJvmTest : ChromeControlsScene() {
	private val first = CoverItem("first", "https://example.com/first.jpg")
	private val second = CoverItem("second", "https://example.com/second.jpg")
	private val action = mutableStateOf<suspend NMVideoPlayer.() -> Unit>({})

	private val source = MovieSource()

	private fun ComposeUiTest.showMovie(live: Boolean = false): NMVideoPlayer {
		source.live = live
		val player = NMVideoPlayer(source)
		val artwork =
			ChromeSlots(backdrop = { state, _ ->
				state.item?.image?.let { url -> Box(Modifier.fillMaxSize().testTag(url)) }
			})
		setContent {
			LaunchedEffect(player) {
				player.setup()
				player.queue(listOf(first, second))
				player.load(first)
			}
			LaunchedEffect(action.value) { action.value(player) }
			VideoChrome(player, FormFactor.Desktop, slots = artwork)
		}
		waitForIdle()
		mainClock.autoAdvance = false
		return player
	}

	private fun ComposeUiTest.change(operation: suspend NMVideoPlayer.() -> Unit) {
		runOnIdle { action.value = operation }
		settle()
	}

	// picture/poster-before
	@Test
	fun theFirstPosterIsVisibleBeforePlay() =
		runComposeUiTest {
			val player = showMovie()
			assertNotEquals(PlayState.PLAYING, player.state().playState)
			onNodeWithTag(first.poster).assertIsDisplayed()
		}

	// picture/poster-update
	@Test
	fun changingEpisodesReplacesThePreviousPoster() =
		runComposeUiTest {
			showMovie()
			onNodeWithTag(first.poster).assertIsDisplayed()
			change { item(second.id, autoplay = false) }
			onNodeWithTag(first.poster).assertDoesNotExist()
			onNodeWithTag(second.poster).assertIsDisplayed()
		}

	// picture/poster-seek
	@Test
	fun seekingWhilePausedRevealsTheRequestedPicture() =
		runComposeUiTest {
			val player = showMovie()
			change {
				play()
				pause()
			}
			onNodeWithTag(first.poster).assertIsDisplayed()
			change { time(30.0) }
			assertEquals(PlayState.PAUSED, player.state().playState)
			assertEquals(30.0, player.state().time)
			onNodeWithTag(BACKDROP_TAG).assertDoesNotExist()
		}

	// picture/poster-hide
	@Test
	fun thePosterClearsWhenTheMovieAdvances() =
		runComposeUiTest {
			val player = showMovie()
			onNodeWithTag(first.poster).assertIsDisplayed()
			change { play() }
			change { source.advance() }
			assertEquals(PlayState.PLAYING, player.state().playState)
			assertEquals(2.0, player.presentedTime())
			onNodeWithTag(BACKDROP_TAG).assertDoesNotExist()
		}

	// picture/live-poster
	@Test
	fun aLivePosterStaysUntilPlaybackAdvancesWithoutAKnownDuration() =
		runComposeUiTest {
			val player = showMovie(live = true)
			onNodeWithTag(first.poster).assertIsDisplayed()
			change { play() }
			onNodeWithTag(first.poster).assertIsDisplayed()
			change { source.advance() }
			assertEquals(PlayState.PLAYING, player.state().playState)
			assertEquals(2.0, player.presentedTime())
			onNodeWithTag(BACKDROP_TAG).assertDoesNotExist()
		}
}

private data class CoverItem(
	override val id: String,
	override val poster: String,
) : VideoPlaylistItem {
	override val url: String = "https://example.com/$id.m3u8"
	override val title: String = id
	override val durationSeconds: Double? = null
	override val progress: WatchProgress? = null
}

private class MovieSource : RecordingVideoBackend() {
	var live = false
	private var position = 0.0

	override fun duration(): Double = if (live) 0.0 else super.duration()

	override fun currentTime(): Double = seeks.lastOrNull() ?: position

	override fun presentedTime(): Double = currentTime()

	fun advance() {
		position = 2.0
		emit(BackendEvents.TIME_UPDATE, position)
	}
}
