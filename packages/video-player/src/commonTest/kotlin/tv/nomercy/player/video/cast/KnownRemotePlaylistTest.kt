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
import tv.nomercy.player.core.events.CastTarget
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.testing.FakeVideoBackend
import tv.nomercy.player.video.NMVideoPlayer
import tv.nomercy.player.video.VideoItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class KnownRemotePlaylistTest {
	private val first = VideoItem("first", "https://example.com/first.mp4")
	private val next = VideoItem("next", "https://example.com/next.mp4")
	private val client = FakeTvControlClient(session = RemotePlayerState(itemId = first.id, playlistLength = 2))

	private suspend fun TestScope.casting(): Pair<NMVideoPlayer, VideoCastPlugin> {
		val controller = RemoteVideoController(client, backgroundScope)
		val plugin = VideoCastPlugin(controller, backgroundScope, FakeCastWaker())
		val backend = FakeVideoBackend()
		val player = NMVideoPlayer(backend, backend, scope = backgroundScope, castSender = plugin)
		player.setup()
		player.queue(listOf(first, next))
		player.addPlugin(plugin)
		player.play()
		assertTrue(player.transferTo(CastTarget("screen", "Screen")))
		runCurrent()
		return player to plugin
	}

	// casting/remote-remove
	@Test
	fun removingTheCurrentEpisodeOnTheReceiverShowsItsSuccessorOnTheSender() =
		runTest {
			val (_, plugin) = casting()
			assertEquals(first.id, plugin.castState.value?.itemId)
			val successor = RemotePlaylistItem(id = next.id, kind = "episode", title = "Next")
			client.emit(RemoteEvent.Playlist(RemotePlaylist(items = listOf(successor), activeIndex = 0)))
			runCurrent()

			val state = requireNotNull(plugin.castState.value)
			assertEquals(1, state.playlistLength)
			assertEquals(successor.id, state.itemId)
			assertEquals(successor.title, state.itemTitle)
		}

	// casting/return
	@Test
	fun losingTheTelevisionResumesThePlayingEpisodeAtItsRemotePosition() =
		runTest {
			val (player, plugin) = casting()
			val playing = client.session.copy(playbackState = RemotePlaybackState.PLAYING, positionMs = 42_000)
			client.emit(RemoteEvent.State(playing))
			runCurrent()
			assertEquals(playing, plugin.castState.value)

			client.emit(RemoteEvent.Device("disconnected"))
			runCurrent()

			assertEquals(RemoteStatus.DISCONNECTED, plugin.status.value)
			assertEquals(42.0, player.time(), 0.5)
			assertEquals(PlayState.PLAYING, player.playState())
		}

	// casting/ending-queue
	@Test
	fun aLateEmptyReceiverQueueCannotClearTheLocalPlaylist() =
		runTest {
			val (player, plugin) = casting()
			client.emit(RemoteEvent.Device("disconnected"))
			client.emit(RemoteEvent.Playlist(RemotePlaylist()))
			runCurrent()

			assertEquals(RemoteStatus.DISCONNECTED, plugin.status.value)
			assertEquals(listOf(first.id, next.id), player.queue().map { it.id })
			assertEquals(first.id, player.item()?.id)
		}
}
