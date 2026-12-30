// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.StreamManifestLoadedPayload
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.core.plugins.audio.audioFocusPlugin
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.core.ports.FocusChange
import tv.nomercy.player.core.ports.FocusLossKind
import tv.nomercy.player.core.ports.TimeRange
import tv.nomercy.player.core.ports.fakes.FakeAudioFocusPort
import tv.nomercy.player.testing.FakeMediaBackend
import tv.nomercy.player.testing.TestItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class KnownPlaybackClockTest {
	private val film = TestItem("film", "https://example.com/film.m3u8")
	private val backend =
		object : FakeMediaBackend() {
			var ranges = emptyList<TimeRange>()

			override fun bufferedRanges(): List<TimeRange> = ranges
		}
	private val errors = mutableListOf<String>()
	private val warnings = mutableListOf<String>()
	private val stalls = mutableListOf<Double>()
	private var ends = 0

	private suspend fun TestScope.open(): ComposedPlayer {
		val player = ComposedPlayer(backend, scope = backgroundScope)
		player.on(CoreEvents.Error) { errors += it.code }
		player.on(CoreEvents.Warning) { warnings += it.code }
		player.on(CoreEvents.BackendStalled) { stalls += it.time }
		player.on(CoreEvents.Ended) { ends++ }
		player.queue(listOf(film))
		player.setup()
		return player
	}

	private suspend fun ComposedPlayer.start() {
		play()
		backend.durationValue = 60.0
		backend.fire(CanonicalBackendEvent.FIRST_FRAME_RENDERED)
		tick(10.0)
	}

	private fun tick(seconds: Double) {
		backend.currentTimeValue = seconds
		backend.fire(CanonicalBackendEvent.TIME_UPDATE)
	}

	// line/initial
	@Test
	fun setupAloneDoesNotCountAsRebuffering() =
		runTest {
			val player = open()
			testScheduler.runCurrent()
			assertEquals(0.0, player.metrics().bufferingEvents)
			assertEquals(emptyList(), stalls)
		}

	// line/live-no-progress
	@Test
	fun freshLivePlaylistsCannotKeepAnEmptyBufferWaitingForever() =
		runTest {
			open().start()
			backend.durationValue = 0.0
			backend.fire(CanonicalBackendEvent.LIVE, true)
			backend.fire(CanonicalBackendEvent.WAITING)
			repeat(15) {
				testScheduler.advanceTimeBy(3_000)
				backend.fire(CanonicalBackendEvent.MANIFEST_LOADED, StreamManifestLoadedPayload(film.url))
			}
			testScheduler.runCurrent()
			assertEquals(listOf(STALLED_CODE), errors)
		}

	// errors/focus-wait
	@Test
	fun aLongInterruptionOfAudioFocusDoesNotFailTheFilm() =
		runTest {
			val player = open()
			val focus = FakeAudioFocusPort()
			player.addPlugin(audioFocusPlugin(player, backgroundScope, duck = {}, openPort = { focus }))
			player.start()
			backend.fire(CanonicalBackendEvent.WAITING)
			testScheduler.advanceTimeBy(1_000)
			focus.simulate(FocusChange.Lost(FocusLossKind.TRANSIENT))
			testScheduler.runCurrent()
			assertEquals(PlayState.PAUSED, player.playState())
			testScheduler.advanceTimeBy(90_000)
			assertEquals(emptyList(), errors)
			focus.simulate(FocusChange.Gained)
			testScheduler.runCurrent()
			assertEquals(PlayState.PLAYING, player.playState())
		}

	// line/no-false-stall
	@Test
	fun endingDuringAWaitCancelsTheStallWarning() =
		runTest {
			open().start()
			backend.fire(CanonicalBackendEvent.WAITING)
			testScheduler.advanceTimeBy(1_000)
			tick(60.0)
			backend.fire(CanonicalBackendEvent.ENDED)
			testScheduler.advanceTimeBy(60_000)
			assertEquals(1, ends)
			assertEquals(emptyList(), stalls)
			assertEquals(emptyList(), warnings)
			assertEquals(emptyList(), errors)
		}

	// line/paused-hole
	@Test
	fun aGapAfterThePausedFrameLeavesThePlayheadInPlace() =
		runTest {
			val player = open()
			player.start()
			player.pause()
			backend.ranges = listOf(TimeRange(0.0, 10.0), TimeRange(10.2, 60.0))
			backend.fire(CanonicalBackendEvent.WAITING)
			testScheduler.advanceTimeBy(60_000)
			assertEquals(10.0, backend.currentTime())
			assertEquals(10.0, player.time())
			assertEquals(PlayState.PAUSED, player.playState())
			assertEquals(emptyList(), errors)
		}

	// errors/overrun
	@Test
	fun aClockRunningFarPastTheFilmMustEndOrFail() =
		runTest {
			val player = open()
			player.start()
			assertEquals(60.0, player.duration())
			var second = 60.0

			fun finished() = ends > 0 || errors.isNotEmpty()
			while (second < 120.0 && !finished()) {
				second++
				tick(second)
				testScheduler.advanceTimeBy(1_000)
			}
			assertTrue(finished(), "Still playing at ${backend.currentTime()} of 60 seconds")
		}
}
