// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.drm.DrmConfig
import tv.nomercy.player.core.drm.DrmPlugin
import tv.nomercy.player.core.drm.DrmScheme
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.StreamLevelSwitchedPayload
import tv.nomercy.player.core.events.StreamManifestLoadedPayload
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.core.player.PlayerPhase
import tv.nomercy.player.core.plugin.MediaSessionPlugin
import tv.nomercy.player.core.plugin.PlayerTransportCommands
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.core.ports.FetchResponse
import tv.nomercy.player.core.ports.Fetcher
import tv.nomercy.player.core.ports.LoadOptions
import tv.nomercy.player.core.ports.fakes.FakeSystemTransport
import tv.nomercy.player.testing.FakeMediaBackend
import tv.nomercy.player.testing.TestItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class KnownPlaybackLifetimeTest {
	private val film = TestItem("film", "https://example.com/film.m3u8")
	private val backend = FakeMediaBackend()

	private suspend fun TestScope.playing(): ComposedPlayer {
		val player = ComposedPlayer(backend, scope = backgroundScope)
		player.queue(listOf(film))
		player.setup()
		player.play()
		return player
	}

	// lifetime/remove-listeners
	@Test
	fun mediaEventsStopReachingTheAppAfterDisposal() =
		runTest {
			val player = playing()
			val durations = mutableListOf<Double>()
			player.on(CoreEvents.Duration) { durations += it }
			backend.durationValue = 80.0
			backend.fire(CanonicalBackendEvent.LOADED_METADATA)
			player.dispose()
			backend.durationValue = 120.0
			backend.fire(CanonicalBackendEvent.LOADED_METADATA)
			backend.fire(CanonicalBackendEvent.DURATION_CHANGE)

			assertEquals(listOf(80.0), durations)
		}

	// lifetime/late-hls
	@Test
	fun aLatePlaylistCannotPublishLevelsOrRestartPlayback() =
		runTest {
			val player = playing()
			val levels = mutableListOf<String>()
			player.on(CoreEvents.StreamLevelSwitched) { levels += it.label }
			player.on(CoreEvents.Playing) { levels += "playing" }
			backend.fire(CanonicalBackendEvent.LEVEL_SWITCHED, StreamLevelSwitchedPayload(1.0, "720p"))
			player.dispose()

			backend.fire(CanonicalBackendEvent.MANIFEST_LOADED, StreamManifestLoadedPayload(film.url))
			backend.fire(CanonicalBackendEvent.LEVEL_SWITCHED, StreamLevelSwitchedPayload(2.0, "1080p"))
			backend.fire(CanonicalBackendEvent.CAN_PLAY)
			backend.fire(CanonicalBackendEvent.PLAYING)
			runCurrent()

			assertEquals(listOf("720p"), levels)
			assertEquals(PlayState.STOPPED, player.playState())
			assertEquals(listOf(film.url), backend.loadedUrls)
		}

	// lifetime/retry-cancel
	@Test
	fun disposalCancelsTheOutstandingNetworkRetry() =
		runTest {
			val player = playing()
			backend.fire(CanonicalBackendEvent.ERROR, "ERROR_CODE_IO_NETWORK_CONNECTION_FAILED")
			advanceTimeBy(StreamRecovery.FIRST_RETRY_DELAY_MS - 1)
			assertEquals(listOf(film.url), backend.loadedUrls)
			player.dispose()
			advanceTimeBy(StreamRecovery.FIRST_RETRY_DELAY_MS * 2)

			assertEquals(listOf(film.url), backend.loadedUrls)
			assertEquals(PlayState.STOPPED, player.playState())
		}

	// lifetime/idle-timer
	@Test
	fun closingWithTheControlsVisibleCancelsTheirDelayedFade() =
		runTest {
			val player = playing()
			val visible = mutableListOf<Boolean>()
			player.on(CoreEvents.Activity) { visible += it.active }
			val interval = player.options().inactivityMs
			advanceTimeBy(interval + 1)
			player.bumpActivity()
			runCurrent()
			player.dispose()
			advanceTimeBy(interval + 1)

			assertEquals(listOf(false, true), visible)
		}

	// lifetime/cancel-timeout
	@Test
	fun closingDuringBufferingPreventsALateTimeoutError() =
		runTest {
			val player = playing()
			val errors = mutableListOf<String>()
			val stalls = mutableListOf<Unit>()
			player.on(CoreEvents.Error) { errors += it.code }
			player.on(CoreEvents.BackendStalled) { stalls += Unit }
			backend.fire(CanonicalBackendEvent.WAITING)
			advanceTimeBy(4_000)
			assertEquals(listOf(Unit), stalls)
			player.dispose()
			advanceTimeBy(60_000)

			assertEquals(emptyList(), errors)
			assertEquals(PlayerPhase.DISPOSED, player.phase())
		}

	// lifetime/clean-controls
	@Test
	fun aDisconnectedSystemMenuCannotPauseTheFilm() =
		runTest {
			val player = playing()
			val menu = FakeSystemTransport()
			val session = MediaSessionPlugin(PlayerTransportCommands(player, backgroundScope)) { menu }
			player.addPlugin(session)
			menu.simulateOsAction("pause")
			runCurrent()
			assertEquals(PlayState.PAUSED, player.playState())
			player.play()
			player.removePlugin(session)
			assertTrue(menu.released)

			menu.simulateOsAction("pause")
			runCurrent()

			assertEquals(PlayState.PLAYING, player.playState())
		}

	// lifetime/late-seek
	@Test
	fun detachingBeforeMetadataCancelsASeekWaitingForIt() =
		runTest {
			val engine = GatedLoadBackend()
			val player = ComposedPlayer(engine, scope = backgroundScope)
			player.setup()
			val metadata = CompletableDeferred<Unit>()
			player.on(CoreEvents.BeforeSeek) { it.delay { metadata.await() } }
			val landed = mutableListOf<Double>()
			player.on(CoreEvents.Seeked) { landed += it.time }
			launch { player.load(film) }
			runCurrent()
			val seeking = launch { player.time(15.0) }
			runCurrent()
			assertTrue(seeking.isActive)
			player.dispose()
			engine.gate(film.url).complete(Unit)
			metadata.complete(Unit)
			runCurrent()

			assertEquals(emptyList(), engine.seekedTo)
			assertEquals(emptyList(), landed)
			assertTrue(seeking.isCompleted)
		}

	// lifetime/late-position
	@Test
	fun aDelayedStartPositionCannotReachTheEngineAfterDisposal() =
		runTest {
			val player = ComposedPlayer(backend, scope = backgroundScope)
			player.setup()
			val release = CompletableDeferred<Unit>()
			val starts = mutableListOf<Double?>()
			player.on(CoreEvents.BeforeLoad) { event ->
				starts += event.data.startAt
				event.delay { release.await() }
			}
			launch { player.load(film, LoadOptions(startPositionMs = 42_000)) }
			runCurrent()
			assertEquals(listOf<Double?>(42.0), starts)
			player.dispose()
			release.complete(Unit)
			runCurrent()

			assertEquals(emptyList(), backend.loadedOptions)
			assertEquals(emptyList(), backend.seekedTo)
		}

	// lifetime/protected-open
	@Test
	fun disposalFinishesWhileTheLicenseServerIsStillSilent() =
		runTest {
			val reply = CompletableDeferred<FetchResponse>()
			val requests = mutableListOf<String>()
			val fetcher =
				Fetcher { url, _ ->
					requests += url
					reply.await()
				}
			val player = ComposedPlayer(backend, scope = backgroundScope, fetcher = fetcher)
			val license = "https://example.com/license"
			val protection = DrmPlugin(DrmConfig(DrmScheme.WIDEVINE, licenseUrl = license))
			player.addPlugin(protection)
			player.setup()
			player.on(CoreEvents.BeforeLoad) { it.delay { protection.fetchLicense(byteArrayOf(1)) } }
			launch { player.load(film) }
			runCurrent()
			assertEquals(listOf(license), requests)

			val closing = launch { player.dispose() }
			runCurrent()
			val closed = closing.isCompleted && player.phase() == PlayerPhase.DISPOSED
			reply.complete(FetchResponse(200, bytes = byteArrayOf(2)))
			runCurrent()

			assertTrue(closed)
			assertEquals(emptyList(), backend.loadedUrls)
		}
}
