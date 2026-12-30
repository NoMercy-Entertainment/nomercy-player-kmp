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
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.TimeUpdate
import tv.nomercy.player.core.plugin.MediaSessionPlugin
import tv.nomercy.player.core.plugin.PlayerTransportCommands
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.core.ports.fakes.FakeSystemTransport
import tv.nomercy.player.testing.FakeMediaBackend
import tv.nomercy.player.testing.TestItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TimelinePreviewsTest {
	private val backend = FakeMediaBackend()
	private val system = FakeSystemTransport()
	private val clip = TestItem("clip", "https://example.com/clip.mp4", "Short film")

	private suspend fun TestScope.loadClip(): ComposedPlayer {
		val player = ComposedPlayer(backend, scope = backgroundScope)
		player.setup()
		player.addPlugin(MediaSessionPlugin(PlayerTransportCommands(player, this)) { system })
		player.queue(listOf(clip))
		player.item(clip.id, autoplay = false)
		return player
	}

	private fun announceLength() {
		backend.durationValue = 91.5
		backend.fire(CanonicalBackendEvent.DURATION_CHANGE)
	}

	// picture/live-duration-infinite
	@Test
	fun liveTimeAdvancesWithoutAnInfiniteLength() =
		runTest {
			backend.durationValue = Double.POSITIVE_INFINITY
			val player = loadClip()
			player.play()
			val ticks = mutableListOf<TimeUpdate>()
			player.on(CoreEvents.Time) { ticks += it }
			val positions = listOf(12.0, 14.0)
			for (seconds in positions) {
				backend.currentTimeValue = seconds
				backend.fire(CanonicalBackendEvent.TIME_UPDATE)
			}
			assertEquals(positions, ticks.map { it.time })
			assertTrue(ticks.all { it.duration == 0.0 && it.percentage.isFinite() })
			assertEquals(14.0, player.stateFlow.value.time)
			assertEquals(0.0, player.stateFlow.value.duration)
		}

	// system-setup/duration-in-state-before-play
	@Test
	fun theLoadedClipGetsItsLengthBeforePlay() =
		runTest {
			val player = loadClip()
			assertEquals(0.0, player.stateFlow.value.duration)
			announceLength()
			val state = player.stateFlow.value
			assertEquals(clip.id, state.item?.id)
			assertEquals(91.5, state.duration)
			assertEquals(0, backend.playCount)
		}

	// system-setup/duration-published-when-known
	@Test
	fun theSystemGetsTheLengthBeforeTheFirstTick() =
		runTest {
			loadClip()
			assertEquals(clip.title, system.lastNowPlaying?.title)
			assertEquals(0L, system.lastNowPlaying?.durationMs)
			announceLength()
			testScheduler.runCurrent()
			assertEquals(91_500L, system.lastNowPlaying?.durationMs)
			assertFalse(system.lastNowPlaying?.isLive ?: true)
		}
}
