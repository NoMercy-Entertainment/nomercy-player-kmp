// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.core.ports.LoadOptions
import tv.nomercy.player.testing.FakeMediaBackend
import tv.nomercy.player.testing.TestItem
import kotlin.test.Test
import kotlin.test.assertEquals

class KnownMovieEndTest {
	private val first = TestItem("opening")
	private val last = TestItem("final")
	private val nextReady = CompletableDeferred<Unit>()
	private val engine =
		object : FakeMediaBackend() {
			override suspend fun load(
				url: String,
				opts: LoadOptions,
			) {
				if (url == last.url) nextReady.await()
				currentTimeValue = opts.startPositionMs / 1000.0
				super.load(url, opts)
			}
		}

	private suspend fun TestScope.movie(autoAdvance: Boolean = true): NMVideoPlayer {
		val player = NMVideoPlayer(backend = engine, scope = backgroundScope, autoAdvance = autoAdvance)
		engine.durationValue = 120.0
		player.setup()
		player.queue(listOf(first, last))
		player.item(first.id, true)
		return player
	}

	private fun TestScope.finish() {
		engine.currentTimeValue = engine.durationValue
		engine.fire(CanonicalBackendEvent.TIME_UPDATE)
		engine.fire(CanonicalBackendEvent.ENDED)
		testScheduler.runCurrent()
	}

	private suspend fun TestScope.finishedMovie(): NMVideoPlayer {
		val player = movie()
		nextReady.complete(Unit)
		player.item(last.id, true)
		finish()
		assertEquals(last.id, player.item()?.id)
		assertEquals(PlayState.PAUSED, player.playState())
		return player
	}

	// queue/end-paused
	@Test
	fun theFinalPauseKeepsTheLastFrame() =
		runTest {
			val player = finishedMovie()
			assertEquals(120.0, player.time())
			assertEquals(120.0, engine.currentTime())
		}

	// start/replay queue/replay
	@Test
	fun playAfterTheFinalFrameRestartsTheSameMovieAtZero() =
		runTest {
			val player = finishedMovie()
			val starts = mutableListOf<Pair<String?, Double>>()
			player.on(CoreEvents.Playing) { starts += player.item()?.id to player.time() }
			player.play()
			testScheduler.runCurrent()
			assertEquals(last.id to 0.0, starts.single())
			assertEquals(PlayState.PLAYING, player.playState())
		}

	@Test
	fun openingAnotherMovieAfterTheEndKeepsItsRequestedStart() =
		runTest {
			val player = finishedMovie()
			player.playItem(first.id, LoadOptions(startPositionMs = 25_000))
			assertEquals(first.id, player.item()?.id)
			assertEquals(25.0, engine.currentTime())
		}

	// queue/pause-boundary
	@Test
	fun disablingAutomaticAdvanceHoldsEachBoundaryUntilTheViewerContinues() =
		runTest {
			val player = movie(autoAdvance = false)
			finish()
			assertEquals(PlayState.PAUSED, player.playState())
			assertEquals(first.id, player.item()?.id)
			nextReady.complete(Unit)
			testScheduler.runCurrent()
			assertEquals(listOf(first.url), engine.loadedUrls)
			player.next()
			assertEquals(last.id, player.item()?.id)
			assertEquals(PlayState.PLAYING, player.playState())
			finish()
			assertEquals(PlayState.PAUSED, player.playState())
			assertEquals(last.id, player.item()?.id)
		}
}
