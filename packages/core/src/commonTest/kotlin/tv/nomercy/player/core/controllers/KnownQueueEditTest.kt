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
import tv.nomercy.player.core.media.PlaylistItem
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.core.player.ShuffleState
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.core.ports.ShuffleStrategy
import tv.nomercy.player.testing.FakeMediaBackend
import tv.nomercy.player.testing.TestItem
import kotlin.test.Test
import kotlin.test.assertEquals

class KnownQueueEditTest {
	private val engine = FakeMediaBackend()
	private val tracks = listOf(TestItem("opening"), TestItem("middle"), TestItem("closing"))
	private val reverse =
		object : ShuffleStrategy {
			override fun <T : PlaylistItem> order(
				items: List<T>,
				currentIndex: Int,
			): List<T> = items.reversed()
		}

	private suspend fun TestScope.playing(index: Int = 0): ComposedPlayer {
		val player = ComposedPlayer(engine, scope = backgroundScope, storage = InMemoryStorage())
		player.setup()
		player.queue(tracks)
		player.item(tracks[index].id, true)
		player.context.queue.setShuffleStrategy(reverse)
		engine.durationValue = 120.0
		engine.currentTimeValue = 37.125
		engine.fire(CanonicalBackendEvent.TIME_UPDATE)
		assertEquals(37.125, player.time())
		return player
	}

	private fun assertPassage(player: ComposedPlayer) {
		assertEquals(tracks.first(), player.item())
		assertEquals(37.125, player.time())
		assertEquals(PlayState.PLAYING, player.playState())
		assertEquals(listOf(tracks.first().url), engine.loadedUrls)
	}

	// queue/insert-past-end
	@Test
	fun insertingBeyondTheQueueAppendsTheItem() =
		runTest {
			val player = playing()
			val extra = TestItem("encore")
			player.queueInsert(listOf(extra), tracks.size + 5)
			assertEquals(tracks + extra, player.queue())
			assertPassage(player)
		}

	// queue/invalid-remove
	@Test
	fun removingBeyondTheEndLeavesTheQueueIntact() =
		runTest {
			val player = playing()
			player.queueRemoveAt(tracks.size)
			assertEquals(tracks, player.queue())
			assertPassage(player)
		}

	// queue/invalid-move
	@Test
	fun movingAMissingItemChangesNothing() =
		runTest {
			val player = playing()
			player.queueMove(tracks.size, 0)
			assertEquals(tracks, player.queue())
			assertPassage(player)
		}

	// queue/move-past-end
	@Test
	fun movingPastTheEndMakesTheItemLast() =
		runTest {
			val player = playing()
			player.queueMove(0, tracks.size + 5)
			assertEquals(tracks.drop(1) + tracks.first(), player.queue())
			assertEquals(tracks.lastIndex, player.index())
			assertPassage(player)
		}

	// queue/shuffle-position
	@Test
	fun shufflingKeepsTheSamePassagePlaying() =
		runTest {
			val player = playing()
			player.shuffleState(ShuffleState.ON)
			assertEquals(tracks.reversed(), player.queue())
			assertPassage(player)
		}

	// queue/replace-position
	@Test
	fun replacingTheListKeepsThePlayingTitleAtItsExactTime() =
		runTest {
			val player = playing()
			val replacement = listOf(TestItem("intro"), tracks.first())
			player.queue(replacement)
			assertEquals(replacement, player.queue())
			assertEquals(1, player.index())
			assertPassage(player)
		}

	// queue/shuffle-order
	@Test
	fun theCustomOrderStillChoosesTheNextTrackAfterAnEdit() =
		runTest {
			val player = playing(2)
			player.shuffleState(ShuffleState.ON)
			player.queuePrepend(listOf(TestItem("intro")))
			player.next()
			assertEquals(tracks[1], player.item())
			assertEquals(tracks[1].url, engine.loadedUrls.last())
			assertEquals(PlayState.PLAYING, player.playState())
		}

	// queue/remove-shuffled
	@Test
	fun removingTheLastPlayingTrackInShuffleLeavesItsNeighborPlaying() =
		runTest {
			val player = playing()
			player.shuffleState(ShuffleState.ON)
			assertEquals(tracks.lastIndex, player.index())
			player.queueRemoveAt(player.index())
			testScheduler.runCurrent()
			assertEquals(tracks[1], player.item())
			assertEquals(player.queue().lastIndex, player.index())
			assertEquals(tracks[1].url, engine.loadedUrls.last())
			assertEquals(PlayState.PLAYING, player.playState())
		}

	// queue/clear-ready
	@Test
	fun clearingAPreparedQueueStopsPlayback() =
		runTest {
			val player = playing()
			player.queueClear()
			testScheduler.runCurrent()
			assertEquals(emptyList(), player.queue())
			assertEquals(null, player.item())
			assertEquals(PlayState.STOPPED, player.playState())
		}
}
