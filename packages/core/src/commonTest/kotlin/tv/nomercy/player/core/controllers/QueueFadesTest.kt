// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.media.MediaList
import tv.nomercy.player.core.media.PlaylistItem
import tv.nomercy.player.core.player.ActionOptions
import tv.nomercy.player.core.player.ActionSource
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.plugins.audio.audioFocusPlugin
import tv.nomercy.player.core.ports.AlwaysGrantedAudioFocus
import tv.nomercy.player.testing.FakeMediaBackend
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class QueueFadesTest {
	// sound-queue/queue-inline-list-never-queued
	@Test
	fun playAfterSetupStartsTheFirstInlineItem() =
		runTest {
			val backend = FakeMediaBackend()
			val player = ComposedPlayer(backend = backend, scope = backgroundScope)
			val inline = items("opening", "finale")
			player.queue(inline)
			player.setup()
			player.ready().await()
			assertEquals(inline.map { it.id }, player.queue().map { it.id })
			player.play()
			runCurrent()
			assertEquals(listOf(inline.first().url), backend.loadedUrls)
			assertEquals(PlayState.PLAYING, player.playState())
		}

	// sound-queue/queue-inline-list-overwrites-consumer
	@Test
	fun installingTheDefaultMediaListPreservesTheAppsQueue() =
		runTest {
			val player = ComposedPlayer(backend = FakeMediaBackend(), scope = backgroundScope)
			player.queue(items("chosen", "later"))
			player.setup(PlayerConfig(mediaList = { MediaList<PlaylistItem>().apply { set(items("default")) } }))
			player.ready().await()
			assertEquals(listOf("chosen", "later"), player.queue().map { it.id })
			player.play()
			runCurrent()
			assertEquals("chosen", player.item()?.id)
		}

	private suspend fun TestScope.source(id: String): ComposedPlayer {
		val player = ComposedPlayer(backend = FakeMediaBackend(), scope = backgroundScope, playerId = id)
		player.setup()
		player.queue(items(id))
		player.addPlugin(audioFocusPlugin(player, backgroundScope, openPort = { AlwaysGrantedAudioFocus }))
		return player
	}

	// sound-queue/station-and-music-both-sound
	@Test
	fun aStationAndRemotelyStartedMusicTakeTurnsOwningLocalSound() =
		runTest {
			val station = source("station")
			val music = source("music")
			try {
				station.play()
				runCurrent()
				assertEquals(PlayState.PLAYING, station.playState())
				music.play(ActionOptions(source = ActionSource.REMOTE))
				runCurrent()
				assertEquals(PlayState.PAUSED, station.playState())
				assertEquals(PlayState.PLAYING, music.playState())
				station.play()
				runCurrent()
				assertEquals(PlayState.PAUSED, music.playState())
				assertEquals(PlayState.PLAYING, station.playState())
			} finally {
				station.dispose()
				music.dispose()
			}
		}
}
