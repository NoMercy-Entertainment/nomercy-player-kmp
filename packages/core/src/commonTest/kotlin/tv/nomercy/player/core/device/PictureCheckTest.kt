// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import kotlin.test.Test
import kotlin.test.assertEquals

private const val FPS = 30.0

// Frames per second of 90 s of a test library episode, made variable rate with ffmpeg mpdecimate.
private val VARIABLE_RATE_FRAMES =
	listOf(
		4,
		6,
		3,
		2,
		3,
		1,
		2,
		3,
		10,
		10,
		1,
		4,
		0,
		1,
		7,
		14,
		17,
		3,
		6,
		11,
		19,
		24,
		24,
		24,
		24,
		4,
		2,
		1,
		2,
		8,
		4,
		4,
		5,
		4,
		1,
		2,
		1,
		4,
		4,
		2,
		15,
		16,
		17,
		18,
		10,
		10,
		18,
		16,
		18,
		17,
		15,
		23,
		24,
		24,
		24,
		24,
		21,
		20,
		24,
		12,
		15,
		8,
		12,
		3,
		19,
		16,
		9,
		8,
		8,
		21,
		10,
		8,
		8,
		8,
		17,
		24,
		18,
		8,
		8,
		10,
		12,
		8,
		9,
		15,
		16,
		17,
		24,
		24,
		24,
		24,
	)

class PictureCheckTest {
	private val check = PictureCheck()

	/** One look each second; [shown] frames reach the screen in each second. */
	private fun looks(
		seconds: Int,
		shown: Int?,
		moves: Boolean = true,
		dropped: Int = 0,
	): List<PictureTrouble> =
		(1..seconds).mapNotNull { second ->
			val sample =
				PlaybackSample(
					seconds = if (moves) second.toDouble() else 0.0,
					nowMs = second * 1_000L,
					isWatchable = true,
					bufferedAheadSeconds = 10.0,
					frames = FrameCount(shown?.let { second * it }, second * dropped),
				)
			check.take(sample, second * FPS.toInt())
		}

	@Test
	fun aThirdOfTheFramesMeansThatPartOfThePictureIsLost() {
		assertEquals(PictureTrouble.FRAMES_MISSING, looks(seconds = 4, shown = 10).first())
	}

	@Test
	fun allFramesAreNoTrouble() {
		assertEquals(emptyList(), looks(seconds = 20, shown = 30))
	}

	@Test
	fun droppedFramesArrivedSoTheyAreStutterAndNoLoss() {
		assertEquals(emptyList(), looks(seconds = 20, shown = 10, dropped = 20))
	}

	@Test
	fun framesThatNobodyCountsAreNoTrouble() {
		assertEquals(emptyList(), looks(seconds = 20, shown = null, dropped = 20))
	}

	@Test
	fun aFilmAtAVariableRateIsNotDamaged() {
		var frames = 0
		val told: List<PictureTrouble> =
			VARIABLE_RATE_FRAMES.mapIndexedNotNull { index, inThisSecond ->
				frames += inThisSecond
				val sample =
					PlaybackSample(
						seconds = index + 1.0,
						nowMs = (index + 1) * 1_000L,
						isWatchable = true,
						bufferedAheadSeconds = 10.0,
						frames = FrameCount(frames, 0),
					)
				check.take(sample, frames)
			}

		assertEquals(emptyList(), told)
	}

	// The testbed's vfr.mp4: 4 s at 30 frames a second, then 4 s at 10. The lead is what a decoder is fed ahead.
	@Test
	fun theTestbedClipAtAVariableRateIsNotDamaged() {
		val times: List<Double> = List(120) { it / 30.0 } + List(40) { 4.0 + it / 10.0 }

		for (lead in listOf(0.0, 0.5)) {
			check.restart()
			val told: List<PictureTrouble> =
				(1..8).mapNotNull { second ->
					val shown: Int = times.count { it < second }
					val sample =
						PlaybackSample(
							seconds = second.toDouble(),
							nowMs = second * 1_000L,
							isWatchable = true,
							bufferedAheadSeconds = 10.0,
							frames = FrameCount(shown, 0),
						)
					check.take(sample, times.count { it < second + lead })
				}

			assertEquals(emptyList(), told)
		}
	}

	@Test
	fun noFrameForEightSecondsIsToldAlsoWhenThePositionStandsStill() {
		assertEquals(emptyList(), looks(seconds = 8, shown = 0, moves = false))
		check.restart()
		assertEquals(listOf(PictureTrouble.NOTHING_SHOWN), looks(seconds = 9, shown = 0, moves = false))
	}
}
