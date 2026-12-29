// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.testing.FakeMediaBackend
import tv.nomercy.player.testing.TestItem
import kotlin.test.Test
import kotlin.test.assertEquals

/** Where a seek may land, what a refused load does, and what the player says after the last item. */
class LimitAndEndTest {
	private val backend = FakeMediaBackend().apply { durationValue = 100.0 }

	private suspend fun TestScope.loaded(): ComposedPlayer {
		val player = ComposedPlayer(backend = backend, scope = backgroundScope)
		player.setup(PlayerConfig())
		player.load(TestItem(id = "a", title = "A", url = "https://s.test/a.mp4"))
		return player
	}

	@Test
	fun aSeekPastAKnownLengthLandsOnTheEnd() =
		runTest {
			val player = loaded()

			player.time(150.0)
			player.time(-5.0)

			assertEquals(listOf(100.0, 0.0), backend.seekedTo)
		}

	@Test
	fun aListenerCannotSendASeekPastTheEnd() =
		runTest {
			val player = loaded()
			player.on(CoreEvents.BeforeSeek) { event -> event.data = event.data.copy(time = 400.0) }

			player.time(10.0)

			assertEquals(listOf(100.0), backend.seekedTo)
		}

	@Test
	fun anUnknownLengthHasNoEndToStopAt() =
		runTest {
			backend.durationValue = 0.0
			val player = loaded()

			player.time(150.0)

			assertEquals(listOf(150.0), backend.seekedTo)
		}

	@Test
	fun aRefusedLoadNeverPlays() =
		runTest {
			val ctx = PlayerContext(backend = backend)
			val queue = QueueController(ctx)
			queue.transport = TransportController(ctx, queue)
			queue.wireQueue()
			ctx.transitionPhase(tv.nomercy.player.core.player.PlayerPhase.READY)
			queue.queue(items("a", "b"))
			queue.item("a", autoplay = false)
			ctx.on(CoreEvents.BeforeLoad) { event -> event.preventDefault() }

			queue.item("b")

			assertEquals(0, backend.playCount)
			assertEquals(1, backend.loadedUrls.size)
		}

	@Test
	fun afterTheLastItemTheStateIsNotPlayingAndNoPauseIsTold() =
		runTest {
			val player = loaded()
			player.play()
			val heard = mutableListOf<String>()
			player.on(CoreEvents.Pause) { heard += "pause" }
			player.on(CoreEvents.Ended) { heard += "ended ${player.playState()}" }

			backend.fire(CanonicalBackendEvent.ENDED)

			assertEquals(PlayState.PAUSED, player.playState())
			assertEquals(listOf("ended ${PlayState.PAUSED}"), heard)
		}

	@Test
	fun toggleAfterTheEndPlaysAgain() =
		runTest {
			val player = loaded()
			player.play()
			backend.fire(CanonicalBackendEvent.ENDED)

			player.togglePlayback()

			assertEquals(2, backend.playCount)
		}
}
