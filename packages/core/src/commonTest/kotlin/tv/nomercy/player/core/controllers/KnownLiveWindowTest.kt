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
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.core.ports.TimeRange
import tv.nomercy.player.testing.FakeVideoBackend
import tv.nomercy.player.testing.TestItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class KnownLiveWindowTest {
	private val engine = WindowBackend()

	private suspend fun TestScope.broadcast(): ComposedPlayer {
		val player = ComposedPlayer(backend = engine, scope = backgroundScope)
		player.setup()
		player.load(TestItem("channel", "https://example.com/channel.m3u8"))
		engine.live = true
		engine.fire(CanonicalBackendEvent.LIVE)
		engine.tick(105.0)
		player.play()
		assertEquals(listOf(engine.window), player.seekable())
		return player
	}

	// live/skip-window
	@Test
	fun skippingStopsAtBothEndsOfTheLiveWindow() =
		runTest {
			val player = broadcast()
			player.rewind(30.0)
			val earliest = engine.currentTime()
			player.forward(60.0)
			assertEquals(listOf(100.0, 120.0), listOf(earliest, engine.currentTime()))
		}

	// live/window-scrub
	@Test
	fun scrubbingThreeQuartersAcrossTheWindowCountsFromItsStart() =
		runTest {
			val player = broadcast()
			player.seekByPercentage(75.0)
			assertEquals(115.0, engine.currentTime())
		}

	// live/disjoint-window
	@Test
	fun theEndOfTheBarSeeksToTheLastRangeWhenTheLiveWindowIsSplit() =
		runTest {
			val player = broadcast()
			engine.ranges = listOf(TimeRange(100.0, 108.0), TimeRange(112.0, 125.0))
			engine.fire(CanonicalBackendEvent.TIME_UPDATE)
			assertEquals(engine.ranges, player.seekable())
			player.seekByPercentage(100.0)
			assertEquals(125.0, engine.currentTime())
		}

	// live/window-expiry
	@Test
	fun resumingAfterThePausedPositionExpiresPlaysInsideTheNewWindow() =
		runTest {
			val player = broadcast()
			player.pause()
			engine.window = TimeRange(110.0, 130.0)
			engine.fire(CanonicalBackendEvent.TIME_UPDATE)
			player.play()
			assertTrue(engine.currentTime() in engine.window, "Resumed at ${engine.currentTime()} outside ${engine.window}")
		}

	// live/user-seek
	@Test
	fun aViewerWhoSeeksBackKeepsThatDelayAsTheBroadcastAdvances() =
		runTest {
			val player = broadcast()
			player.time(102.0)
			assertEquals(102.0, engine.currentTime())
			engine.tick(102.0)
			engine.window = TimeRange(105.0, 125.0)
			engine.tick(107.0)
			player.pause()
			player.play()
			assertEquals(18.0, engine.window.end - player.time())
			assertEquals(listOf(102.0), engine.seekedTo)
			assertEquals(1.0, engine.playbackRate())
		}

	private class WindowBackend : FakeVideoBackend() {
		var ranges = listOf(TimeRange(100.0, 120.0))
		var window: TimeRange
			get() = ranges.single()
			set(value) {
				ranges = listOf(value)
			}

		override fun seekableRanges(): List<TimeRange> = ranges

		override fun duration(): Double = 150.0
	}
}
