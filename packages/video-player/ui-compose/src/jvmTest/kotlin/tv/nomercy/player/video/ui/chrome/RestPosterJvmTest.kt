// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.chrome

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import tv.nomercy.player.video.NMVideoPlayer
import tv.nomercy.player.video.item.VideoPlaylistItem
import tv.nomercy.player.video.item.WatchProgress
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class RestPosterJvmTest {
	private data class Film(
		override val id: String,
		override val poster: String?,
	) : VideoPlaylistItem {
		override val title = id
		override val url = "https://example.com/$id.mp4"
		override val durationSeconds: Double? = null
		override val progress: WatchProgress? = null
	}

	// queue/reset-poster
	@Test
	fun aVideoWithoutArtworkClearsThePreviousPoster() = checkSelection(null)

	// queue/switch-poster
	@Test
	fun selectingAnotherVideoReplacesThePoster() = checkSelection("https://example.com/second.jpg")

	private fun checkSelection(poster: String?) =
		runComposeUiTest {
			val first = Film("first", "https://example.com/first.jpg")
			val second = Film("second", poster)
			val player = NMVideoPlayer(RecordingVideoBackend())
			val selected = mutableStateOf(first)
			var displayed: Pair<String?, String?>? = null
			setContent {
				LaunchedEffect(selected.value) {
					if (selected.value == first) {
						player.setup()
						player.queue(listOf(first, second))
					} else {
						player.item(second.id, autoplay = false)
					}
				}
				val item = rememberChromeState(player).item
				SideEffect { displayed = item?.let { it.title to it.image } }
			}
			waitForIdle()
			assertEquals(first.title to first.poster, displayed)

			runOnIdle { selected.value = second }
			waitForIdle()
			assertEquals(second.title to second.poster, displayed)
		}
}
