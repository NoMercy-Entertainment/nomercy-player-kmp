// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.preferences

import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.controllers.InMemoryStorage
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.ports.SubtitleTrack
import tv.nomercy.player.testing.FakeVideoBackend
import tv.nomercy.player.video.NMVideoPlayer
import tv.nomercy.player.video.VideoItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SavedSubtitleSurvivesACleanStartTest {
	@Test
	fun theSavedStyledPickIsStillStoredAfterTheFirstItemLoads() =
		runTest {
			val storage = InMemoryStorage()
			storage.set(SUBTITLE_KEY, """{"language":"eng","kind":"Full","format":"ass","explicit":true}""")
			val backend = FakeVideoBackend()
			val styled = SubtitleTrack(id = "s-ass", language = "eng", label = "English (Full)", format = "ass")
			backend.subtitleTracks = listOf(styled.copy(id = "s-vtt", format = "vtt"), styled)
			val player = NMVideoPlayer(backend = backend, video = backend, storage = storage)
			player.setup(PlayerConfig())
			val plugin = VideoPreferencesPlugin(player, VideoPreferencesOptions())
			player.addPlugin(plugin)
			player.queue(listOf(VideoItem(id = "a", url = "https://media.example.test/a.m3u8", title = "A")))
			player.item("a")
			player.emit(CoreEvents.MediaReady, Unit)
			plugin.awaitWrites()

			assertEquals("ass", plugin.savedSubtitle()?.format, "the saved choice was erased when the first item loaded")
			assertEquals(styled.id, player.subtitle()?.id)
			player.subtitle(null)
			plugin.awaitWrites()
			assertNull(plugin.savedSubtitle(), "an explicit captions-off choice must still clear the saved track")
		}

	private companion object {
		const val SUBTITLE_KEY = "nmplayer-video-preferences-subtitle"
	}
}
