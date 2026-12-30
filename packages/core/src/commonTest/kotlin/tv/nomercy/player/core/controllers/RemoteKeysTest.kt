// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.plugin.MediaSessionPlugin
import tv.nomercy.player.core.plugin.PlayerTransportCommands
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.core.ports.LoadOptions
import tv.nomercy.player.core.ports.TransportPlaybackState
import tv.nomercy.player.core.ports.fakes.FakeSystemTransport
import tv.nomercy.player.testing.FakeMediaBackend
import tv.nomercy.player.testing.TestItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

@OptIn(ExperimentalCoroutinesApi::class)
class RemoteKeysTest {
	private val next = TestItem("next", "https://example.com/next.mp4")
	private val ready = CompletableDeferred<Unit>()
	private val backend =
		object : FakeMediaBackend() {
			override suspend fun load(
				url: String,
				opts: LoadOptions,
			) {
				if (url == next.url) {
					fire(CanonicalBackendEvent.LOAD_START)
					ready.await()
				}
				super.load(url, opts)
			}
		}

	// line-start/transport-pause-before-first-frame
	@Test
	fun systemPauseWhileOpeningRevealsControlsAndAllowsResume() =
		runTest {
			val system = FakeSystemTransport()
			val player = ComposedPlayer(backend, scope = backgroundScope)
			val visibility = mutableListOf<Boolean>()
			player.on(CoreEvents.Activity) { visibility += it.active }
			player.setup(PlayerConfig(inactivityMs = 4_000L))
			player.addPlugin(MediaSessionPlugin(PlayerTransportCommands(player, this)) { system })
			player.queue(listOf(TestItem("first", "https://example.com/first.mp4"), next))
			player.play()
			advanceTimeBy(4_001L)
			assertEquals(false, visibility.last())
			val opening = launch(start = CoroutineStart.UNDISPATCHED) { player.item(next.id, autoplay = true) }
			assertFalse(opening.isCompleted)
			system.simulateOsAction("pause")
			testScheduler.runCurrent()
			val visibleWhileLoading = visibility.last()
			ready.complete(Unit)
			opening.join()
			assertEquals(PlayState.PAUSED, player.playState())
			assertEquals(TransportPlaybackState.PAUSED, system.lastState)
			system.simulateOsAction("play")
			testScheduler.runCurrent()
			val resumed = player.stateFlow.value
			assertEquals(next.id, resumed.item?.id)
			assertEquals(PlayState.PLAYING, player.playState())
			assertEquals(TransportPlaybackState.PLAYING, system.lastState)
			assertEquals(true, visibleWhileLoading)
		}
}
