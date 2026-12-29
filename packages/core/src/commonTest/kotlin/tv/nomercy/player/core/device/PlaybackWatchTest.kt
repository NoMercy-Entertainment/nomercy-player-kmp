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
import kotlin.test.assertNull

class PlaybackWatchTest {
	private val watch = PlaybackWatch()

	/** One look per second at a healthy film of 24 frames per second; [change] breaks one thing. */
	private fun play(
		seconds: IntRange,
		change: (second: Int, sample: PlaybackSample) -> PlaybackSample = { _, sample -> sample },
	): Pair<Int, ReasonCode>? =
		seconds.firstNotNullOfOrNull { second ->
			val healthy =
				PlaybackSample(
					seconds = second.toDouble(),
					nowMs = second * 1_000L,
					isWatchable = true,
					bufferedAheadSeconds = 20.0,
					frames = FrameCount(presented = second * 24, dropped = 0),
					soundBuffers = second * 40,
				)
			watch.take(change(second, healthy))?.let { reason -> second to reason }
		}

	@Test
	fun aFilmThatPlaysWellHasNoReason() {
		assertNull(play(0..120))
	}

	@Test
	fun soundWithoutOnePictureIsABlackPicture() {
		val seen = play(0..60) { _, sample -> sample.copy(frames = FrameCount(presented = 0, dropped = 0)) }
		assertEquals(5 to ReasonCode.MEASURED_BLACK_PICTURE, seen)
	}

	@Test
	fun aPictureWithoutSoundIsNoSoundOnlyWhenTheSourceHasSound() {
		assertEquals(5 to ReasonCode.MEASURED_NO_SOUND, play(0..60) { _, sample -> sample.copy(soundBuffers = 0) })
		watch.restart()
		assertNull(play(0..60) { _, sample -> sample.copy(soundBuffers = null) })
	}

	@Test
	fun standingStillWithDataIsADecodeErrorAndWithoutDataItIsNot() {
		val standsStill = { second: Int, sample: PlaybackSample -> sample.copy(seconds = minOf(second, 3).toDouble()) }
		assertEquals(13 to ReasonCode.MEASURED_DECODE_ERROR, play(0..60, standsStill))
		watch.restart()
		assertNull(play(0..60) { second, sample -> standsStill(second, sample).copy(bufferedAheadSeconds = 0.5) })
	}

	@Test
	fun waitingForDataIsNoTimeStandingStill() {
		val seen = play(0..14) { second, sample ->
			val ahead = if (second < 12) 0.5 else 20.0
			sample.copy(seconds = minOf(second, 3).toDouble(), bufferedAheadSeconds = ahead)
		}
		assertNull(seen)
	}

	@Test
	fun droppedFramesCountOnlyWhenTheyStayTooMany() {
		val oneBadMoment = play(0..60) { second, sample ->
			sample.copy(frames = FrameCount(second * 24, dropped = if (second >= 5) 40 else 0))
		}
		assertNull(oneBadMoment)

		watch.restart()
		val stutters = play(0..60) { second, sample -> sample.copy(frames = FrameCount(second * 18, second * 6)) }
		assertEquals(10 to ReasonCode.MEASURED_DROPPED_FRAMES, stutters)
	}

	@Test
	fun onlyStutterFromTheFirstFrameIsFromStart() {
		play(0..60) { second, sample -> sample.copy(frames = FrameCount(second * 18, second * 6)) }
		assertEquals(true, watch.isFromStart)

		watch.restart()
		val later = play(0..99) { second, sample ->
			val bad = maxOf(second - 80, 0)
			sample.copy(frames = FrameCount(second * 24 - bad * 6, bad * 6))
		}
		assertEquals(ReasonCode.MEASURED_DROPPED_FRAMES, later?.second)
		assertEquals(false, watch.isFromStart)
	}

	@Test
	fun aPauseOrSeekStartsTheMeasurementAgain() {
		val seen = play(0..9) { second, sample ->
			sample.copy(isWatchable = second != 4, frames = FrameCount(presented = 0, dropped = 0))
		}
		assertNull(seen)
	}
}
