// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.music.queue

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.music.NMMusicPlayer
import tv.nomercy.player.testing.FakeMediaBackend
import tv.nomercy.player.testing.TestItem
import kotlin.test.Test
import kotlin.test.assertEquals

class EndOfTrackTest {
	private val backend = FakeMediaBackend()

	private suspend fun TestScope.playing(id: String): NMMusicPlayer {
		val player = NMMusicPlayer(backend, scope = backgroundScope, id = "end-of-track")
		player.queue(listOf(TestItem("a"), TestItem("b"), TestItem("c")))
		player.addPlugin(AutoAdvancePlugin(player))
		player.setup()
		player.playItem(id)
		runCurrent()
		return player
	}

	private fun TestScope.end() {
		backend.fire(CanonicalBackendEvent.ENDED)
		runCurrent()
	}

	@Test
	fun aPickAtTheEndOfATrackWinsFromTheNextOne() =
		runTest {
			val player = playing("b")
			player.on(CoreEvents.Ended) {
				backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) { player.item("a") }
			}
			end()
			assertEquals("a", player.item()?.id)
			assertEquals(TestItem("a").url, backend.loadedUrls.last())
		}

	@Test
	fun theTrackAfterAPickStillStartsByItself() =
		runTest {
			val player = playing("b")
			val pick =
				player.on(CoreEvents.Ended) {
					backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) { player.item("a") }
				}
			end()
			pick.dispose()
			end()
			assertEquals("b", player.item()?.id)
		}
}
