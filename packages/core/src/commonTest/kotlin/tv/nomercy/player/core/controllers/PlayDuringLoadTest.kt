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
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.core.player.PlayerPhase
import tv.nomercy.player.core.ports.LoadOptions
import tv.nomercy.player.testing.FakeMediaBackend
import kotlin.test.Test
import kotlin.test.assertEquals

// An engine whose load ends when the test says so, and how.
private class OpeningBackend : FakeMediaBackend() {
	val opened = CompletableDeferred<Unit>()
	var asked: Int = 0

	override suspend fun load(
		url: String,
		opts: LoadOptions,
	) {
		asked++
		opened.await()
		super.load(url, opts)
	}
}

class PlayDuringLoadTest {
	private val backend = OpeningBackend()
	private val ctx = PlayerContext(backend = backend)
	private val queue = QueueController(ctx)
	private val transport = TransportController(ctx, queue)
	private val heard = mutableListOf<String>()

	init {
		queue.transport = transport
		queue.wireQueue()
		ctx.transitionPhase(PlayerPhase.READY)
		ctx.on(CoreEvents.Play) { heard += "play" }
		ctx.on(CoreEvents.ItemFailed) { heard += "itemFailed" }
		ctx.on(CoreEvents.PlayPrevented) { heard += "playPrevented ${it.reason}" }
	}

	private fun TestScope.loadThenPlay(): Pair<Job, Job> {
		val item = items("a").single()
		queue.queue(listOf(item))
		val load = launch(start = CoroutineStart.UNDISPATCHED) { runCatching { ctx.load(item) } }
		val play = launch(start = CoroutineStart.UNDISPATCHED) { transport.play() }
		return load to play
	}

	@Test
	fun stopDuringTheFirstLoadWithdrawsPlayAndReadiness() =
		runTest {
			queue.queue(items("a"))
			val ready = EventLog().capture(ctx, CoreEvents.MediaReady)
			val opening = launch(start = CoroutineStart.UNDISPATCHED) { transport.play() }
			assertEquals(1, backend.asked)

			transport.stop()
			backend.opened.complete(Unit)
			opening.join()

			assertEquals(PlayState.STOPPED, ctx.playState)
			assertEquals(0, backend.playCount)
			assertEquals(0, ready.size)
			assertEquals(null, ctx.loadedItemId)
		}

	@Test
	fun playWaitsForTheOpenLoadThenPlays() =
		runTest {
			val (load, play) = loadThenPlay()

			assertEquals(emptyList(), heard)
			assertEquals(0, backend.playCount)

			backend.opened.complete(Unit)
			load.join()
			play.join()

			assertEquals(listOf("play"), heard)
			assertEquals(1, backend.playCount)
			assertEquals(1, backend.asked)
		}

	@Test
	fun aPauseDuringTheWaitWins() =
		runTest {
			val (load, play) = loadThenPlay()

			transport.pause()
			backend.opened.complete(Unit)
			load.join()
			play.join()

			assertEquals(emptyList(), heard)
			assertEquals(0, backend.playCount)
		}

	@Test
	fun aStopDuringTheWaitWins() =
		runTest {
			val (load, play) = loadThenPlay()

			transport.stop()
			backend.opened.complete(Unit)
			load.join()
			play.join()

			assertEquals(emptyList(), heard)
			assertEquals(0, backend.playCount)
		}

	@Test
	fun aLoadThatFailsIsNeverSaidToPlay() =
		runTest {
			val (load, play) = loadThenPlay()

			backend.opened.completeExceptionally(IllegalStateException("no"))
			load.join()
			play.join()

			assertEquals(listOf("itemFailed"), heard)
			assertEquals(0, backend.playCount)
		}

	@Test
	fun aLoadThatAListenerDropsIsToldAsNothingLoaded() =
		runTest {
			val gate = CompletableDeferred<Unit>()
			ctx.on(CoreEvents.BeforeLoad) { event ->
				event.delay {
					gate.await()
					event.preventDefault()
				}
			}
			val (load, play) = loadThenPlay()

			gate.complete(Unit)
			load.join()
			play.join()

			assertEquals(listOf("playPrevented nothing-loaded"), heard)
			assertEquals(0, backend.playCount)
		}
}
