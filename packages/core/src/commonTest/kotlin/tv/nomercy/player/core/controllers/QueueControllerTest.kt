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
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.core.player.PlayerPhase
import tv.nomercy.player.core.ports.LoadOptions
import tv.nomercy.player.testing.FakeMediaBackend
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

// An engine whose load for each url finishes only when the test says so.
internal class GatedLoadBackend : FakeMediaBackend() {
	val gates: MutableMap<String, CompletableDeferred<Unit>> = mutableMapOf()

	fun gate(url: String): CompletableDeferred<Unit> = gates.getOrPut(url) { CompletableDeferred() }

	override suspend fun load(
		url: String,
		opts: LoadOptions,
	) {
		gate(url).await()
		super.load(url, opts)
	}
}

class QueueControllerTest {
	@Test
	fun removingTheLastPlayingTitleStopsTheEngine() =
		runTest {
			val rig = Rig().ready()
			rig.queue.queue(items("a", "b"))
			rig.transport.play()
			rig.queue.queueRemoveAt(0)
			assertEquals("b", rig.ctx.loadedItemId)
			rig.queue.queueRemoveAt(0)

			assertNull(rig.ctx.loadedItemId)
			assertEquals(PlayState.STOPPED, rig.ctx.playState)
			assertEquals(1, rig.backend.stopCount)
		}

	@Test
	fun aJumpPlaysAndARemovedCurrentItemGivesWayWithoutStartingAPausedPlayer() =
		runTest {
			val backend = FakeMediaBackend()
			val player = ComposedPlayer(backend = backend, scope = backgroundScope)
			player.setup()
			player.queue(items("a", "b", "c"))
			player.play()

			player.seekToIndex(2)
			assertEquals("https://example.test/b", backend.loadedUrls.last())
			assertEquals(2, backend.playCount)

			player.pause()
			player.queueRemove("b")
			assertEquals("https://example.test/c", backend.loadedUrls.last())
			assertEquals(PlayState.PAUSED, player.playState())

			player.seekToIndex(1)
			assertEquals("https://example.test/a", backend.loadedUrls.last())
			assertEquals(3, backend.playCount)
			assertEquals(PlayState.PLAYING, player.playState())
		}

	@Test
	fun anOlderSlowLoadCannotLeaveTheWrongMediaLoaded() =
		runTest {
			val backend = GatedLoadBackend()
			val ctx = PlayerContext(backend = backend)
			val queue = QueueController(ctx)
			queue.transport = TransportController(ctx, queue)
			queue.wireQueue()
			ctx.transitionPhase(PlayerPhase.READY)
			queue.queue(items("a", "b"))

			val first = launch(start = CoroutineStart.UNDISPATCHED) { queue.item("a") }
			val second = launch(start = CoroutineStart.UNDISPATCHED) { queue.item("b") }
			backend.gate("https://example.test/b").complete(Unit)
			backend.gate("https://example.test/a").complete(Unit)
			first.join()
			second.join()

			assertEquals("b", queue.item()?.id)
			assertEquals("b", ctx.loadedItemId)
			assertEquals("https://example.test/b", backend.loadedUrls.last())
			assertEquals(1, backend.playCount)
		}

	@Test
	fun settingTheQueueStartsAtTheFirstItemAndAnnouncesBoth() =
		runTest {
			val rig = Rig()
			val queues = EventLog().capture(rig.ctx, CoreEvents.Queue)
			val current = EventLog().capture(rig.ctx, CoreEvents.Item)

			rig.queue.queue(items("a", "b", "c"))

			assertEquals("a", rig.queue.item()?.id)
			assertEquals(0, rig.queue.index())
			assertEquals(3, queues.last().items.size)
			assertEquals("a", current.last().item?.id)
		}

	@Test
	fun wiringTheQueueTwiceDoesNotDoubleItsEvents() =
		runTest {
			val rig = Rig()
			val queues = EventLog().capture(rig.ctx, CoreEvents.Queue)

			rig.queue.wireQueue()
			rig.queue.queue(items("a"))

			assertEquals(1, queues.size)
		}

	@Test
	fun appendingSaysWhereTheNewItemsStart() =
		runTest {
			val rig = Rig()
			rig.queue.queue(items("a"))
			val appended = EventLog().capture(rig.ctx, CoreEvents.QueueAppend)

			rig.queue.queueAppend(items("b", "c"))

			assertEquals(1, appended.single().from)
			assertEquals(3, rig.queue.queueLength())
		}

	@Test
	fun prependingKeepsThePlayingItemPlaying() =
		runTest {
			val rig = Rig()
			rig.queue.queue(items("b"))
			val prepended = EventLog().capture(rig.ctx, CoreEvents.QueuePrepend)

			rig.queue.queuePrepend(items("a"))

			assertEquals(1, prepended.size)
			assertEquals(listOf("a", "b"), rig.queue.queue().map { it.id })
			assertEquals("b", rig.queue.item()?.id)
		}

	// Every name heard on the bus, with the index a listener reads at that moment.
	private fun heardDuring(edit: QueueController.() -> Unit): List<Pair<String, Int>> {
		val rig = Rig()
		rig.queue.queue(items("a", "b", "c"))
		rig.queue.seekToIndex(2)
		val heard = mutableListOf<Pair<String, Int>>()
		CoreEvents.all.forEach { key -> rig.ctx.on(key) { heard += key.name to rig.queue.index() } }
		heard.clear()

		rig.queue.edit()

		assertEquals("b", rig.queue.item()?.id)
		return heard
	}

	@Test
	fun anEditInFrontOfThePlayingItemIsHeardAsAQueueChangeOnly() {
		assertEquals(queueChange("queue:insert", 3), heardDuring { queueInsert(items("x", "y"), 0) })
		assertEquals(queueChange("queue:prepend", 2), heardDuring { queuePrepend(items("x")) })
		assertEquals(queueChange("queue:move", 0), heardDuring { queueMove(0, 2) })
		assertEquals(queueChange("queue:remove", 0), heardDuring { queueRemove("a") })
	}

	private fun queueChange(
		name: String,
		index: Int,
	): List<Pair<String, Int>> = listOf(name to index, "queue" to index, "queue:mutated" to index)

	@Test
	fun removingReportsWhatWentAndFromWhere() =
		runTest {
			val rig = Rig()
			rig.queue.queue(items("a", "b", "c"))
			val removed = EventLog().capture(rig.ctx, CoreEvents.QueueRemove)

			rig.queue.queueRemoveAt(1)

			assertEquals("b", removed.single().id)
			assertEquals(1, removed.single().index)
			assertEquals(listOf("a", "c"), rig.queue.queue().map { it.id })
		}

	@Test
	fun shufflingAndSortingBothAnnounceThemselves() =
		runTest {
			val rig = Rig()
			rig.queue.queue(items("c", "a", "b", "d"))
			val shuffles = EventLog().capture(rig.ctx, CoreEvents.QueueShuffle)
			val sorts = EventLog().capture(rig.ctx, CoreEvents.QueueSort)

			rig.queue.queueShuffle()
			rig.queue.queueSort(compareBy { it.id })

			assertEquals(1, shuffles.size)
			assertEquals(1, sorts.size)
			assertEquals(listOf("a", "b", "c", "d"), rig.queue.queue().map { it.id })
		}

	@Test
	fun lookupAndPeekingDoNotMoveTheCursor() =
		runTest {
			val rig = Rig()
			rig.queue.queue(items("a", "b", "c"))
			rig.queue.item("b")

			assertEquals(2, rig.queue.queueIndexOf("c"))
			assertEquals(-1, rig.queue.queueIndexOf("nope"))
			assertEquals("c", rig.queue.peekNext()?.id)
			assertEquals("a", rig.queue.peekPrevious()?.id)
			assertEquals(1, rig.queue.index())
		}

	@Test
	fun jumpingToAPositionCountsFromOne() =
		runTest {
			val rig = Rig()
			rig.queue.queue(items("a", "b", "c"))

			rig.queue.seekToIndex(3)

			assertEquals(2, rig.queue.index())
			assertEquals("c", rig.queue.item()?.id)
		}

	@Test
	fun jumpingPastTheEndDoesNothingRatherThanPlayingTheLastTrack() =
		runTest {
			val rig = Rig()
			rig.queue.queue(items("a", "b", "c"))
			rig.queue.seekToIndex(1)

			rig.queue.seekToIndex(99)

			assertEquals(0, rig.queue.index())
		}

	@Test
	fun jumpingToZeroIsARejectedCallNotASilentOffByOne() =
		runTest {
			val rig = Rig()
			rig.queue.queue(items("a", "b"))

			assertFailsWith<IllegalArgumentException> { rig.queue.seekToIndex(0) }
		}

	@Test
	fun theBacklogHasItsOwnEventsSeparateFromTheQueue() =
		runTest {
			val rig = Rig()
			val backlogAppends = EventLog().capture(rig.ctx, CoreEvents.BacklogAppend)
			val queueAppends = EventLog().capture(rig.ctx, CoreEvents.QueueAppend)

			rig.queue.backlogAppend(items("a"))

			assertEquals(listOf("a"), rig.queue.backlog().map { it.id })
			assertEquals(1, backlogAppends.size)
			assertEquals(0, queueAppends.size)
		}

	@Test
	fun choosingAnItemBeforeSetupMovesTheCursorWithoutLoading() =
		runTest {
			val rig = Rig()
			rig.queue.queue(items("a", "b"))

			rig.queue.item("b")

			// Building a queue ahead of time must not start playback.
			assertEquals("b", rig.queue.item()?.id)
			assertEquals(0, rig.backend.loadedUrls.size)
		}

	@Test
	fun playingAnItemLoadsItThenStartsIt() =
		runTest {
			val rig = Rig().ready()
			rig.queue.queue(items("a", "b"))

			rig.queue.playItem("b")

			assertEquals("b", rig.queue.item()?.id)
			assertEquals(listOf("https://example.test/b"), rig.backend.loadedUrls)
			assertEquals(1, rig.backend.playCount)
		}

	@Test
	fun choosingAnItemPlaysItUnlessToldNotTo() =
		runTest {
			// Picking an item is a decision to watch it. This asserted the opposite,
			// and the old default it was written against is what left a queue pick,
			// an episode dialog and a remote all loading onto a still frame.
			val rig = Rig().ready()
			rig.queue.queue(items("a", "b"))

			rig.queue.item("b")

			assertEquals(listOf("https://example.test/b"), rig.backend.loadedUrls)
			assertEquals(1, rig.backend.playCount)
		}

	@Test
	fun choosingAnItemWithAutoplayOffOnlyLoadsIt() =
		runTest {
			val rig = Rig().ready()
			rig.queue.queue(items("a", "b"))

			rig.queue.item("b", autoplay = false)

			assertEquals(listOf("https://example.test/b"), rig.backend.loadedUrls)
			assertEquals(0, rig.backend.playCount)
		}

	@Test
	fun choosingAnItemThatIsNotThereChangesNothing() =
		runTest {
			val rig = Rig().ready()
			rig.queue.queue(items("a", "b"))

			rig.queue.item("nope")

			assertEquals("a", rig.queue.item()?.id)
			assertEquals(0, rig.backend.loadedUrls.size)
		}

	@Test
	fun clearingTheQueueLeavesNothingCurrent() =
		runTest {
			val rig = Rig()
			rig.queue.queue(items("a", "b"))
			val cleared = EventLog().capture(rig.ctx, CoreEvents.QueueClear)

			rig.queue.queueClear()

			assertEquals(2, cleared.single().previousLength)
			assertNull(rig.queue.item())
			assertTrue(rig.queue.queue().isEmpty())
		}
}
