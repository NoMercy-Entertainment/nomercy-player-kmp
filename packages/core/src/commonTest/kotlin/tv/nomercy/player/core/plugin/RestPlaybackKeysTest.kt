// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.plugin

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.controllers.ComposedPlayer
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.core.ports.LoadOptions
import tv.nomercy.player.core.ports.TransportPlaybackState
import tv.nomercy.player.core.ports.fakes.FakeSystemTransport
import tv.nomercy.player.testing.FakeMediaBackend
import tv.nomercy.player.testing.TestItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RestPlaybackKeysTest {
	private val song = TestItem("song", "https://example.com/song.mp3")
	private val backend =
		object : FakeMediaBackend() {
			override suspend fun load(
				url: String,
				opts: LoadOptions,
			) {
				durationValue = 120.0
				currentTimeValue = opts.startPositionMs / 1000.0
				super.load(url, opts)
			}
		}
	private val system = FakeSystemTransport()

	private suspend fun TestScope.queuedPlayer(): ComposedPlayer {
		val player = ComposedPlayer(backend, scope = backgroundScope)
		player.setup()
		player.addPlugin(MediaSessionPlugin(PlayerTransportCommands(player, backgroundScope)) { system })
		player.queue(listOf(song))
		testScheduler.runCurrent()
		return player
	}

	private fun TestScope.pressPlay(player: ComposedPlayer) {
		val started = mutableListOf<String?>()
		backend.on(CanonicalBackendEvent.PLAYING) { started += backend.loadedUrls.lastOrNull() }
		system.simulateOsAction("play")
		testScheduler.runCurrent()
		assertEquals(song.id, player.item()?.id)
		assertEquals(listOf<String?>(song.url), started)
		assertEquals(PlayState.PLAYING, player.playState())
		assertEquals(TransportPlaybackState.PLAYING, system.lastState)
	}

	// system-media/idle-toggle
	@Test
	fun thePlayKeyLoadsAndStartsAnIdleQueue() =
		runTest {
			val player = queuedPlayer()
			assertTrue(backend.loadedUrls.isEmpty())

			pressPlay(player)
		}

	// system-media/ended-toggle
	@Test
	fun thePlayKeyRestartsTheFinishedItemAtTheBeginning() =
		runTest {
			val player = queuedPlayer()
			player.play()
			backend.currentTimeValue = backend.durationValue
			backend.fire(CanonicalBackendEvent.TIME_UPDATE)
			backend.fire(CanonicalBackendEvent.ENDED)
			testScheduler.runCurrent()
			assertEquals(TransportPlaybackState.STOPPED, system.lastState)
			assertEquals(backend.durationValue, backend.currentTime())
			assertEquals(backend.durationValue, player.time())

			pressPlay(player)

			assertEquals(0.0, player.time())
			assertEquals(0.0, backend.currentTime())
		}
}
