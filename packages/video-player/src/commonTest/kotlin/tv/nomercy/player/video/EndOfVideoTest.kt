// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.player.RepeatState
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.testing.FakeMediaBackend
import tv.nomercy.player.testing.TestItem
import kotlin.test.Test
import kotlin.test.assertEquals

class EndOfVideoTest {
	private val backend = FakeMediaBackend()

	private suspend fun TestScope.playing(
		id: String,
		config: PlayerConfig = PlayerConfig(),
	): NMVideoPlayer {
		val player = NMVideoPlayer(backend = backend, scope = backgroundScope)
		player.queue(listOf(TestItem("a"), TestItem("b"), TestItem("c")))
		player.setup(config)
		player.item(id)
		runCurrent()
		return player
	}

	private fun TestScope.end() {
		backend.fire(CanonicalBackendEvent.ENDED)
		runCurrent()
	}

	@Test
	fun anExternalQueueOwnerCanStopAutomaticAdvance() =
		runTest {
			val player = playing("a", PlayerConfig(autoAdvance = false))
			end()
			assertEquals("a", player.item()?.id)
		}

	@Test
	fun theNextVideoStartsWhenOneEnds() =
		runTest {
			val player = playing("a")
			end()
			assertEquals("b", player.item()?.id)
		}

	@Test
	fun aVideoThatRepeatsStartsAgainWhenItEnds() =
		runTest {
			val player = playing("a")
			player.repeatState(RepeatState.ONE)
			end()
			assertEquals("a", player.item()?.id)
			assertEquals(List(2) { TestItem("a").url }, backend.loadedUrls)
		}

	@Test
	fun aPickAtTheEndOfAVideoWinsFromTheNextOne() =
		runTest {
			val player = playing("b")
			player.on(CoreEvents.Ended) {
				backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) { player.item("a") }
			}
			end()
			assertEquals("a", player.item()?.id)
			assertEquals(TestItem("a").url, backend.loadedUrls.last())
		}
}
