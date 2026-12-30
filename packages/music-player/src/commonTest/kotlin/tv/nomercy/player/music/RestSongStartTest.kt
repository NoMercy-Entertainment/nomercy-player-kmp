// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.music

import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.controllers.InMemoryStorage
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.ports.DefaultPreloadStrategy
import tv.nomercy.player.testing.FakeMediaBackend
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class RestSongStartTest {
	private val song = Track("song", url = "https://example.com/song.mp3")

	// start/history-return
	@Test
	fun restoringTheSameSongWithoutAutoplayKeepsItSilent() =
		runTest {
			val engine = FakeMediaBackend()
			val player = NMMusicPlayer(engine, scope = backgroundScope, storage = InMemoryStorage())
			player.setup()
			try {
				player.queue(listOf(song))
				player.item(song.id, autoplay = true)
				assertEquals(PlayState.PLAYING, player.playState())
				player.pause()
				val starts = mutableListOf<Unit>()
				player.on(CoreEvents.Playing) { starts += Unit }
				player.item(song.id, autoplay = false)
				assertEquals(2, engine.loadedOptions.size)
				assertEquals(song.url, engine.loadedUrls.last())
				assertFalse(engine.loadedOptions.last().autoplay)
				assertTrue(starts.isEmpty())
				assertNotEquals(PlayState.PLAYING, player.playState())
			} finally {
				player.dispose()
			}
		}

	// start/preload-override
	@Test
	fun autoplayLoadsTheSongWithPreloadingOff() =
		runTest {
			val engine = FakeMediaBackend()
			val player = NMMusicPlayer(engine, scope = backgroundScope, storage = InMemoryStorage())
			player.setup(PlayerConfig(preloadLeadSeconds = 0.0))
			try {
				player.setPreloadStrategy(DefaultPreloadStrategy(leadSeconds = 0.0))
				player.queue(listOf(song))
				assertTrue(engine.loadedUrls.isEmpty())
				player.item(song.id, autoplay = true)
				assertEquals(listOf(song.url), engine.loadedUrls)
				assertEquals(PlayState.PLAYING, player.playState())
			} finally {
				player.dispose()
			}
		}
}
