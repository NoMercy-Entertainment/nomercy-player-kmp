// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.errors.CoreErrorCodes
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.PlayerErrorEvent
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.core.ports.LoadOptions
import tv.nomercy.player.testing.FakeMediaBackend
import tv.nomercy.player.testing.TestItem
import kotlin.test.Test
import kotlin.test.assertEquals

// The reload a network failure schedules, and what happens while it waits.
class DelayedRecoveryReloadTest {
	private class FlakyBackend : FakeMediaBackend() {
		var refuseLoads: Boolean = false

		override suspend fun load(
			url: String,
			opts: LoadOptions,
		) {
			if (refuseLoads) error("server is down")
			super.load(url, opts)
		}
	}

	private val networkDrop = "ERROR_CODE_IO_NETWORK_CONNECTION_FAILED"

	@Test
	fun aDirectRetryWithoutAnotherLoadStartAnnouncesReadinessOnce() =
		runTest {
			val stream = TestItem("stream")
			val backend =
				object : FakeMediaBackend() {
					override suspend fun load(
						url: String,
						opts: LoadOptions,
					) {
						if (url == stream.url && url !in loadedUrls) {
							loadedUrls += url
							fire(CanonicalBackendEvent.LOAD_START)
						} else {
							super.load(url, opts)
						}
					}
				}
			val player = ComposedPlayer(backend = backend, scope = backgroundScope)
			player.queue(listOf(TestItem("a")))
			player.setup()
			player.play()
			var ready = 0
			player.on(CoreEvents.MediaReady) { ready++ }
			player.load(stream)
			backend.fire(CanonicalBackendEvent.ERROR, networkDrop)
			advanceTimeBy(StreamRecovery.FIRST_RETRY_DELAY_MS + 1)

			assertEquals(listOf(stream.url, stream.url), backend.loadedUrls.takeLast(2))
			assertEquals(1, ready)
		}

	@Test
	fun aNetworkFailureReloadsTheSameItemAtThePositionItDiedOn() =
		runTest {
			val backend = FakeMediaBackend()
			val player = ComposedPlayer(backend = backend, scope = backgroundScope)
			player.queue(listOf(TestItem("a")))
			player.setup()
			player.play()
			val loadsBeforeTheDrop: Int = backend.loadedUrls.size
			backend.currentTimeValue = 42.5

			backend.fire(CanonicalBackendEvent.ERROR, networkDrop)
			advanceTimeBy(StreamRecovery.FIRST_RETRY_DELAY_MS + 1)

			assertEquals(loadsBeforeTheDrop + 1, backend.loadedUrls.size)
			assertEquals("https://example.test/a", backend.loadedUrls.last())
			assertEquals(42_500L, backend.loadedOptions.last().startPositionMs)
			assertEquals(true, backend.loadedOptions.last().autoplay)
		}

	/** Like ExoPlayer: a load stops what plays and waits for play. */
	private class StoppingBackend : FakeMediaBackend() {
		override suspend fun load(
			url: String,
			opts: LoadOptions,
		) {
			fire(CanonicalBackendEvent.LOAD_START, url)
			super.load(url, opts)
		}
	}

	@Test
	fun aFilmThatPlayedPlaysOnAfterTheReload() =
		runTest {
			val backend = StoppingBackend()
			val player = ComposedPlayer(backend = backend, scope = backgroundScope)
			player.queue(listOf(TestItem("a")))
			player.setup()
			player.play()

			backend.fire(CanonicalBackendEvent.ERROR, networkDrop)
			advanceTimeBy(StreamRecovery.FIRST_RETRY_DELAY_MS + 1)

			assertEquals(2, backend.loadedUrls.size)
			assertEquals(PlayState.PLAYING, player.playState())
			assertEquals(2, backend.playCount)
		}

	@Test
	fun aFilmPausedBeforeTheReloadStaysPaused() =
		runTest {
			val backend = StoppingBackend()
			val player = ComposedPlayer(backend = backend, scope = backgroundScope)
			player.queue(listOf(TestItem("a")))
			player.setup()
			player.play()

			backend.fire(CanonicalBackendEvent.ERROR, networkDrop)
			player.pause()
			advanceTimeBy(StreamRecovery.FIRST_RETRY_DELAY_MS + 1)

			assertEquals(2, backend.loadedUrls.size)
			assertEquals(false, backend.loadedOptions.last().autoplay)
			assertEquals(PlayState.PAUSED, player.playState())
			assertEquals(1, backend.playCount)
		}

	@Test
	fun aPendingReloadIsDroppedOnceTheViewerMovedToAnotherItem() =
		runTest {
			val backend = FakeMediaBackend()
			val player = ComposedPlayer(backend = backend, scope = backgroundScope)
			player.queue(listOf(TestItem("a"), TestItem("b")))
			player.setup()
			player.play()

			backend.fire(CanonicalBackendEvent.ERROR, networkDrop)
			player.next()
			advanceTimeBy(5_000)

			assertEquals(
				listOf("https://example.test/a", "https://example.test/b"),
				backend.loadedUrls,
			)
		}

	@Test
	fun aFailedReloadIsReportedThroughTheErrorPath() =
		runTest {
			val backend = FlakyBackend()
			val player = ComposedPlayer(backend = backend, scope = backgroundScope)
			player.queue(listOf(TestItem("a")))
			player.setup()
			player.play()
			val errors: MutableList<PlayerErrorEvent> = mutableListOf()
			var backendErrors = 0
			player.on(CoreEvents.Error) { errors += it }
			player.on(CoreEvents.BackendError) { backendErrors += 1 }

			backend.refuseLoads = true
			backend.fire(CanonicalBackendEvent.ERROR, networkDrop)
			advanceTimeBy(5_000)

			assertEquals(listOf(CoreErrorCodes.LOAD_FAILED), errors.map { it.code })
			assertEquals(1, backendErrors)
		}
}
