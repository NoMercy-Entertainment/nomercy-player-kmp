// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package tv.nomercy.player.video.cast

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.plugins.cast.GoogleCastLoad
import tv.nomercy.player.testing.FakeVideoBackend
import tv.nomercy.player.video.NMVideoPlayer
import tv.nomercy.player.video.item.VideoPlaylistItem
import tv.nomercy.player.video.item.WatchProgress
import kotlin.test.Test
import kotlin.test.assertEquals

private data class Film(
	override val id: String = "film",
	override val url: String = "/films/film.mpd?v=2",
	override val title: String? = "A film",
	override val poster: String? = "/art/poster.jpg",
	override val thumbnail: String? = "/art/thumb.jpg",
	override val durationSeconds: Double? = null,
	override val progress: WatchProgress? = null,
) : VideoPlaylistItem

private suspend fun TestScope.loadOf(item: VideoPlaylistItem): GoogleCastLoad {
	val room = Room(this)
	val backend = FakeVideoBackend()
	val player = NMVideoPlayer(backend, backend, scope = backgroundScope)
	player.setup(PlayerConfig(baseUrl = "https://media.example.com", baseImageUrl = "https://img.example.com"))
	player.queue(listOf(item))
	player.addPlugin(CastSenderPlugin(player, backgroundScope, room.sender))
	runCurrent()
	room.cast.join()
	runCurrent()
	return room.cast.loads.single()
}

/** What a video item becomes on the receiver: the web sender's rules. */
class VideoCastLoadTest {
	// cast-behavior 57
	@Test
	fun thePictureAndTheMediaGoAsAddressesTheReceiverCanFetch() =
		runTest {
			val load: GoogleCastLoad = loadOf(Film())

			assertEquals(listOf("https://img.example.com/art/poster.jpg"), load.images)
			assertEquals("https://media.example.com/films/film.mpd?v=2", load.contentId)
			assertEquals("application/dash+xml", load.contentType)
		}

	// cast-behavior 39
	@Test
	fun aReceiverThatAlreadyPlaysTheFilmIsNotLoadedAgain() =
		runTest {
			val room = Room(this)
			val backend = FakeVideoBackend()
			val player = NMVideoPlayer(backend, backend, scope = backgroundScope)
			player.setup(PlayerConfig(baseUrl = "https://media.example.com"))
			player.queue(listOf(Film()))
			player.addPlugin(CastSenderPlugin(player, backgroundScope, room.sender))
			runCurrent()
			room.cast.join(contentId = "https://media.example.com/films/film.mpd?v=2")
			runCurrent()

			assertEquals(emptyList(), room.cast.loads)
		}

	// cast-behavior 57
	@Test
	fun theThumbnailIsThePictureOfAnItemWithoutAPoster() =
		runTest {
			val load: GoogleCastLoad = loadOf(Film(poster = null))

			assertEquals(listOf("https://img.example.com/art/thumb.jpg"), load.images)
		}
}
