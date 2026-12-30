// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.chrome

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.video.NMVideoPlayer
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class StartPlaybackJvmTest {
	// line-start/tracks-menus-empty
	@Test
	fun tracksArrivingWithoutBufferingFillAllThreeMenus() =
		runComposeUiTest {
			val backend =
				object : RecordingVideoBackend() {
					var available = false

					override fun audioTracks() = if (available) super.audioTracks() else emptyList()

					override fun subtitleTracks() = if (available) super.subtitleTracks() else emptyList()

					override fun qualityLevels() = if (available) super.qualityLevels() else emptyList()
				}
			val player = NMVideoPlayer(backend, backend)
			var latest: ChromeState? = null
			setContent { latest = rememberChromeState(player) }
			waitForIdle()
			val before = requireNotNull(latest)
			assertEquals(emptyList(), before.audioTracks)
			assertEquals(emptyList(), before.subtitleTracks)
			assertEquals(emptyList(), before.qualityLevels)

			runOnIdle {
				backend.available = true
				player.emit(CoreEvents.StreamsReady, Unit)
			}
			waitForIdle()

			val after = requireNotNull(latest)
			assertEquals(RecordingVideoBackend.TRACKS, after.audioTracks)
			assertEquals(RecordingVideoBackend.SUBTITLES, after.subtitleTracks)
			assertEquals(RecordingVideoBackend.LEVELS, after.qualityLevels)
		}
}
