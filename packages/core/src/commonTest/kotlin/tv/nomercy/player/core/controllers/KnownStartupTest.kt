// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.errors.CoreErrorCodes
import tv.nomercy.player.core.errors.PlayerError
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.core.player.PlayerPhase
import tv.nomercy.player.core.player.RepeatState
import tv.nomercy.player.core.plugin.MediaSessionPlugin
import tv.nomercy.player.core.plugin.PlayerTransportCommands
import tv.nomercy.player.core.plugin.PlayerVolumeCommands
import tv.nomercy.player.core.plugins.audio.VolumeMemoryPlugin
import tv.nomercy.player.core.ports.BackendState
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.core.ports.Storage
import tv.nomercy.player.core.ports.fakes.FakeSystemTransport
import tv.nomercy.player.testing.FakeMediaBackend
import tv.nomercy.player.testing.TestItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private class RestrictedEngine : FakeMediaBackend() {
	var allowed = false

	override suspend fun play() {
		check(allowed) { "Automatic start refused" }
		super.play()
	}
}

class KnownStartupTest {
	private val first = TestItem("opening")
	private val playing = mutableListOf<String>()
	private val prevented = mutableListOf<String>()

	private suspend fun TestScope.prepared(
		engine: FakeMediaBackend,
		storage: Storage = InMemoryStorage(),
	): ComposedPlayer {
		engine.durationValue = 120.0
		val player = ComposedPlayer(engine, scope = backgroundScope, storage = storage)
		player.setup()
		player.queue(listOf(first))
		player.on(CoreEvents.Playing) { playing += requireNotNull(player.item()).id }
		player.on(CoreEvents.PlayPrevented) { prevented += it.reason.orEmpty() }
		return player
	}

	// start/idle
	@Test
	fun aFreshPlayerIsIdleWithNoSelection() =
		runTest {
			val player = ComposedPlayer(FakeMediaBackend(), scope = backgroundScope)
			val snapshot = player.stateFlow.value
			assertEquals(PlayerPhase.IDLE, snapshot.phase)
			assertEquals(PlayState.IDLE, player.playState())
			assertEquals(PlayState.IDLE, snapshot.playState)
			assertEquals(null, snapshot.item)
			assertEquals(0.0, snapshot.time)
		}

	// start/invalid-list
	@Test
	fun startingAQueueWithoutPlayableAddressesNamesTheMissingAddress() =
		runTest {
			val engine = FakeMediaBackend()
			val player = prepared(engine)
			player.queue(listOf(first.copy(url = ""), TestItem("last", url = "")))
			val failure = assertFailsWith<PlayerError> { player.play() }
			assertEquals(CoreErrorCodes.MISSING_URL, failure.code)
			assertEquals(emptyList(), playing)
			assertEquals(emptyList(), engine.loadedUrls)
		}

	// start/first-ready
	@Test
	fun theFirstPlayCompletesOnlyAfterTheTitleOpens() =
		runTest {
			val engine = GatedLoadBackend()
			val player = prepared(engine)
			val request = launch(start = CoroutineStart.UNDISPATCHED) { player.play() }
			assertFalse(request.isCompleted)
			assertEquals(emptyList(), playing)
			engine.gate(first.url).complete(Unit)
			request.join()
			assertEquals(listOf(first.id), playing)
			assertEquals(PlayState.PLAYING, player.playState())
		}

	// queue/clear-loading
	@Test
	fun aStoppedAndClearedQueueCannotStartWhenPreparationFinishes() =
		runTest {
			val engine = GatedLoadBackend()
			val player = prepared(engine)
			val request = launch(start = CoroutineStart.UNDISPATCHED) { player.play() }
			assertFalse(request.isCompleted)
			player.stop()
			player.queueClear()
			engine.gate(first.url).complete(Unit)
			request.join()
			assertEquals(emptyList(), playing)
			assertEquals(PlayState.STOPPED, player.playState())
			assertEquals(null, player.item())
		}

	// queue/remove-loop
	@Test
	fun removingTheOnlyRepeatingTitleCancelsItsPendingStart() =
		runTest {
			val engine = GatedLoadBackend()
			val player = prepared(engine)
			player.repeatState(RepeatState.ONE)
			val request = launch(start = CoroutineStart.UNDISPATCHED) { player.play() }
			assertFalse(request.isCompleted)
			player.queueRemove(first.id)
			testScheduler.runCurrent()
			val finishedBeforeResponse = request.isCompleted
			engine.gate(first.url).complete(Unit)
			request.join()
			testScheduler.runCurrent()
			assertEquals(emptyList(), playing)
			assertEquals(PlayState.STOPPED, player.playState())
			assertEquals(null, player.item())
			assertTrue(finishedBeforeResponse, "The removed title still waited for its response")
		}

	// start/blocked-autoplay
	@Test
	fun aRefusedAutomaticStartLeavesTheTitlePausedAndReportsTheRefusal() =
		runTest {
			val player = prepared(RestrictedEngine())
			player.item(first.id, autoplay = true)
			assertEquals(PlayState.PAUSED, player.playState())
			assertEquals(listOf("backend-refused"), prevented)
			assertEquals(emptyList(), playing)
		}

	// start/refusal-retry
	@Test
	fun theSystemPlayButtonStartsTheTitleAfterAutoplayWasRefused() =
		runTest {
			val engine = RestrictedEngine()
			val player = prepared(engine)
			val system = FakeSystemTransport()
			player.addPlugin(MediaSessionPlugin(PlayerTransportCommands(player, backgroundScope)) { system })
			try {
				player.item(first.id, autoplay = true)
			} catch (refusal: IllegalStateException) {
				assertEquals("Automatic start refused", refusal.message)
			}
			assertEquals(PlayState.PAUSED, player.playState())
			engine.allowed = true
			system.simulateOsAction("play")
			testScheduler.runCurrent()
			assertEquals(listOf(first.id), playing)
			assertEquals(PlayState.PLAYING, player.playState())
			assertEquals(listOf("backend-refused"), prevented)
		}

	private class QuietEngine : FakeMediaBackend() {
		var status = BackendState.PAUSED

		override suspend fun play() = Unit

		override fun state() = status
	}

	// start/silent-refusal
	@Test
	fun autoplayThatStaysPausedWithoutAnErrorIsReportedToTheApp() =
		runTest {
			val player = prepared(QuietEngine())
			player.item(first.id, autoplay = true)
			testScheduler.advanceTimeBy(30_000)
			testScheduler.runCurrent()
			assertTrue(prevented.singleOrNull()?.isNotBlank() == true, "refusals: $prevented")
			assertEquals(PlayState.PAUSED, player.playState())
		}

	// start/late-autoplay
	@Test
	fun aBriefWaitForPlaybackAfterBufferingDoesNotReportARefusal() =
		runTest {
			val engine = QuietEngine()
			val player = prepared(engine)
			player.item(first.id, autoplay = true)
			engine.fire(CanonicalBackendEvent.WAITING)
			engine.fire(CanonicalBackendEvent.CAN_PLAY)
			testScheduler.advanceTimeBy(250)
			engine.status = BackendState.PLAYING
			engine.fire(CanonicalBackendEvent.PLAYING)
			testScheduler.advanceTimeBy(30_000)
			assertEquals(listOf(first.id), playing)
			assertEquals(emptyList(), prevented)
			assertEquals(PlayState.PLAYING, player.playState())
		}

	// start/storage-denied
	@Test
	fun aDeniedVolumeWriteLeavesPlaybackAndVolumeUsable() =
		runTest {
			val writes = mutableListOf<String>()
			val storage =
				object : Storage {
					override suspend fun get(key: String): String? = null

					override suspend fun remove(key: String) = Unit

					override suspend fun set(
						key: String,
						value: String,
					) {
						writes += key
						error("Storage denied")
					}
				}
			val player = prepared(FakeMediaBackend(), storage)
			player.addPlugin(VolumeMemoryPlugin(PlayerVolumeCommands(player, backgroundScope)))
			testScheduler.runCurrent()
			player.volume(35)
			testScheduler.runCurrent()
			assertTrue(writes.isNotEmpty())
			player.play()
			assertEquals(35, player.volume())
			assertEquals(listOf(first.id), playing)
			assertEquals(PlayState.PLAYING, player.playState())
		}
}
