// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.preferences

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.controllers.InMemoryStorage
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.SubtitlePayload
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.ports.Storage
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

	@Test
	fun aQueuedSaveKeepsTheTrackThatWasPickedBeforeTheListChanged() =
		runTest {
			// Block the first restore so the write cannot run until the list has changed.
			val gate = CompletableDeferred<Unit>()
			val backing = InMemoryStorage()
			val storage =
				object : Storage by backing {
					override suspend fun get(key: String): String? {
						if (key == SUBTITLE_KEY) gate.await()
						return backing.get(key)
					}
				}
			val backend = FakeVideoBackend()
			val styled = SubtitleTrack(id = "s-ass", language = "eng", label = "English (Full)", format = "ass")
			backend.subtitleTracks = listOf(styled)
			val player = NMVideoPlayer(backend = backend, video = backend, storage = storage)
			player.setup(PlayerConfig())
			val plugin = VideoPreferencesPlugin(player, VideoPreferencesOptions())
			player.addPlugin(plugin)
			player.subtitle(styled)
			backend.subtitleTracks = listOf(styled.copy(id = "other", language = "nld", format = "vtt"))
			gate.complete(Unit)
			plugin.awaitWrites()

			assertEquals("ass", plugin.savedSubtitle()?.format)
			assertEquals("eng", plugin.savedSubtitle()?.language)
		}

	@Test
	fun aSelectionWhoseIndexIsGoneIsNotAnOffCommand() =
		runTest {
			val storage = InMemoryStorage()
			storage.set(SUBTITLE_KEY, """{"language":"eng","format":"ass","explicit":true}""")
			val backend = FakeVideoBackend()
			val player = NMVideoPlayer(backend = backend, video = backend, storage = storage)
			player.setup(PlayerConfig())
			val plugin = VideoPreferencesPlugin(player, VideoPreferencesOptions())
			player.addPlugin(plugin)
			player.emit(CoreEvents.Subtitle, SubtitlePayload(track = 1.0))
			plugin.awaitWrites()

			assertEquals("ass", plugin.savedSubtitle()?.format)
		}

	@Test
	fun anAccountLanguageRestoresTheMatchingFullTrackAcrossIsoCodes() =
		runTest {
			val storage = InMemoryStorage()
			storage.set(SUBTITLE_KEY, """{"language":"en"}""")
			val backend = FakeVideoBackend()
			val styled = SubtitleTrack(id = "s-ass", language = "eng", label = "English (Full)", format = "ass")
			backend.subtitleTracks = listOf(styled.copy(id = "signs", label = "English (Signs)", language = "en"), styled)
			val player = NMVideoPlayer(backend = backend, video = backend, storage = storage)
			player.setup(PlayerConfig())
			val plugin = VideoPreferencesPlugin(player, VideoPreferencesOptions())
			player.addPlugin(plugin)
			plugin.awaitWrites()

			assertEquals(styled.id, player.subtitle()?.id)
		}

	private companion object {
		const val SUBTITLE_KEY = "nmplayer-video-preferences-subtitle"
	}
}
