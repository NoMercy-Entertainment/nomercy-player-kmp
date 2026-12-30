// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.chrome

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.core.ports.TimeRange
import tv.nomercy.player.video.NMVideoPlayer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class KnownLiveReadoutTest {
	private val engine = Broadcast()

	private suspend fun TestScope.open(): NMVideoPlayer {
		val player = NMVideoPlayer(backend = engine, video = engine, scope = backgroundScope)
		player.setup()
		player.load(ChromeTestItem(title = "Channel", url = "https://example.com/channel.m3u8"))
		assertTrue(player.live())
		return player
	}

	// live/end
	@Test
	fun theLiveReadoutCountsDownOnceTheBroadcastEnds() =
		runTest {
			val player = open()
			assertEquals("0:00", player.readout())
			engine.finish()
			assertFalse(player.live())
			assertEquals("-0:15", player.readout())
		}

	@Test
	fun copyingTheControlsKeepsTheBroadcastWindow() =
		runTest {
			val player = open()
			val controls = chromeStateOf(player, player.state(), null)
			assertEquals(0.25f, controls.copy(muted = true).progress)
		}

	// live/window-progress
	@Test
	fun theBarShowsOneQuarterWhenFiveOfTwentyAvailableSecondsHavePlayed() =
		runTest {
			val player = open()
			assertEquals(listOf(TimeRange(100.0, 120.0)), player.seekable())
			assertEquals(0.25f, chromeStateOf(player, player.state(), null).progress)
		}

	private fun NMVideoPlayer.readout(): String {
		val bar = chromeStateOf(this, state(), null)
		return remainingReadout(bar.timeSeconds, bar.durationSeconds, showRemaining = true)
	}

	private class Broadcast : RecordingVideoBackend() {
		private var open = true

		override fun isLive(): Boolean = open

		override fun currentTime(): Double = 105.0

		override fun duration(): Double = if (open) 0.0 else 120.0

		override fun seekableRanges(): List<TimeRange> = listOf(TimeRange(100.0, 120.0))

		fun finish() {
			open = false
			emit(CanonicalBackendEvent.LIVE)
			emit(CanonicalBackendEvent.DURATION_CHANGE)
			emit(CanonicalBackendEvent.TIME_UPDATE)
		}
	}
}
