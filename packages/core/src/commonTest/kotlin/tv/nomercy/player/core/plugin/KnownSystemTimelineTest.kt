// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.plugin

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.controllers.ComposedPlayer
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.PlaySource
import tv.nomercy.player.core.events.TimeUpdate
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.ports.fakes.FakeSystemTransport
import tv.nomercy.player.testing.FakeMediaBackend
import tv.nomercy.player.testing.TestItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class KnownSystemTimelineTest {
	private val transport = FakeSystemTransport()
	private val backend = FakeMediaBackend()

	private suspend fun TestScope.startPlayer(): ComposedPlayer {
		val player = ComposedPlayer(backend = backend, scope = backgroundScope)
		player.setup(PlayerConfig())
		player.addPlugin(MediaSessionPlugin(PlayerTransportCommands(player, backgroundScope)) { transport })
		player.queue(listOf(TestItem("track", title = "Moonrise")))
		player.play()
		return player
	}

	// sound/rate-change
	@Test
	fun choosingASupportedSpeedChangesTheEngineAndAnnouncesTheRate() =
		runTest {
			val player = startPlayer()
			val rates = mutableListOf<Double>()
			val confirmed = mutableListOf<Double>()
			player.on(CoreEvents.PlaybackRate) { rates += it.rate }
			player.on(CoreEvents.BackendRateChange) { confirmed += it.rate }

			player.playbackRate(1.5)

			assertEquals(1.5, backend.playbackRate())
			assertEquals(listOf(1.5), rates)
			assertEquals(rates, confirmed)
		}

	// sound/keep-manual-rate
	@Test
	fun theSystemClockResumesAtTheSpeedChosenWhileBuffering() =
		runTest {
			val player = startPlayer()
			player.emit(CoreEvents.BackendWaiting, Unit)
			player.playbackRate(1.5)
			assertEquals(0.0, transport.lastPlaybackRate)

			player.emit(CoreEvents.Playing, Unit)

			assertEquals(1.5, backend.playbackRate())
			assertEquals(1.5, transport.lastPlaybackRate)
		}

	// system-media/position-limit
	@Test
	fun theSystemScrubberStopsAtTheDurationEvenWhenTheLastTickOvershoots() =
		runTest {
			val player = startPlayer()
			player.emit(CoreEvents.Time, TimeUpdate(time = 61.0, duration = 60.0, percentage = 100.0))
			player.emit(CoreEvents.Pause, PlaySource())

			assertEquals(60_000L, transport.lastNowPlaying?.durationMs)
			assertEquals(60_000L, transport.lastPositionMs)
		}

	// system-media/unknown-duration
	@Test
	fun anUnknownDurationReplacesThePreviousTimelineWithAnOpenOne() =
		runTest {
			val player = startPlayer()
			player.emit(CoreEvents.Time, TimeUpdate(time = 6.0, duration = 60.0, percentage = 10.0))
			assertEquals(60_000L, transport.lastNowPlaying?.durationMs)

			player.emit(CoreEvents.Time, TimeUpdate(time = 7.0, duration = Double.NaN, percentage = 0.0))
			player.emit(CoreEvents.Pause, PlaySource())

			val item = assertNotNull(transport.lastNowPlaying)
			assertEquals(0L, item.durationMs)
			assertEquals(7_000L, transport.lastPositionMs)
		}
}
