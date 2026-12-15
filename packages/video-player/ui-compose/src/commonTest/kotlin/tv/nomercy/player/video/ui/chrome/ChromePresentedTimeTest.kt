// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.chrome

import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.core.player.PlayerState
import tv.nomercy.player.video.NMVideoPlayer
import kotlin.test.Test
import kotlin.test.assertEquals

// The clock label reads the time of the frame on screen, the clock the subtitles
// already use. The snapshot's time is the engine's cached report, a few hundred
// milliseconds old, so a label drawn from it lags the picture.
class ChromePresentedTimeTest {
	@Test
	fun aPlayingLabelShowsTheSecondOfTheFrameOnScreenNotTheStaleSnapshot() {
		val player = NMVideoPlayer(PresentedBackend(presented = 12.4))

		val state: ChromeState = chromeStateOf(player, playing(time = 10.0), item = null)

		assertEquals(12.0, state.timeSeconds)
	}

	@Test
	fun aPausedLabelKeepsTheSnapshotTimeSoASeekTargetIsNotOverwrittenByTheOldFrame() {
		val player = NMVideoPlayer(PresentedBackend(presented = 12.4))

		val state: ChromeState = chromeStateOf(player, playing(time = 10.0).copy(playState = PlayState.PAUSED), item = null)

		assertEquals(10.0, state.timeSeconds)
	}

	@Test
	fun anUnusableFrameTimeFallsBackToTheSnapshot() {
		listOf(Double.NaN, -1.0, Double.POSITIVE_INFINITY).forEach { unusable ->
			val player = NMVideoPlayer(PresentedBackend(presented = unusable))

			val state: ChromeState = chromeStateOf(player, playing(time = 10.0), item = null)

			assertEquals(10.0, state.timeSeconds, "presented time $unusable")
		}
	}

	@Test
	fun anEngineWithNoFrameClockShowsThePlayersOwnTime() {
		val player = NMVideoPlayer(PresentedBackend(presented = null, reported = 13.9))

		val state: ChromeState = chromeStateOf(player, playing(time = 10.0), item = null)

		assertEquals(13.0, state.timeSeconds)
	}

	private fun playing(time: Double): PlayerState =
		PlayerState(playState = PlayState.PLAYING, time = time, duration = 600.0)
}

private class PresentedBackend(
	private val presented: Double?,
	private val reported: Double = 0.0,
) : RecordingVideoBackend() {
	override fun presentedTime(): Double? = presented

	override fun currentTime(): Double = reported
}
