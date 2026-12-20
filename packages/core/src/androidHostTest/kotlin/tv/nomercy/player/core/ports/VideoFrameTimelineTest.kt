// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.video.VideoFrameMetadataListener
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

@androidx.annotation.OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VideoFrameTimelineTest {
	private val seen = mutableListOf<Long>()
	private val frames = VideoFrameTimeline { pts, _ -> seen += pts }
	private val format = Format.Builder().build()

	private fun VideoFrameMetadataListener.frame(
		ptsUs: Long,
		releaseNs: Long,
	) = onVideoFrameAboutToBeRendered(ptsUs, releaseNs, format, null)

	@Test
	fun retiringTheOutgoingDecoderClearsItsPictureBeforeTheNewEpisodeStarts() {
		val old = frames.listener
		old.frame(100_000_000L, 10L)
		assertEquals(100.0, frames.timeAt(11L))
		frames.reset()
		old.frame(100_041_708L, 15L)
		assertNull(frames.timeAt(16L))
		assertEquals(listOf(100_000_000L), seen)
	}

	@Test
	fun lateReportsFromBothSidesOfARapidSeekCannotReplaceTheTarget() {
		val before = frames.listener
		frames.reset()
		val skipped = frames.listener
		frames.reset()
		frames.listener.frame(2_002_000L, 100L)
		frames.listener.frame(2_043_708L, 141L)
		skipped.frame(60_000_000L, 113L)
		before.frame(7_500_000L, 120L)
		assertEquals(2.002, frames.timeAt(140L))
		assertEquals(2.043708, frames.timeAt(141L))
		assertEquals(listOf(2_002_000L, 2_043_708L), seen)
	}

	@Test
	fun pausedRedrawCannotPublishAnUnreleasedPictureOrReplayAnOlderCue() {
		val listener = frames.listener
		listener.frame(120_995_000L, 10L)
		listener.frame(121_037_000L, 60L)
		listener.frame(121_037_000L, C.TIME_UNSET)
		assertEquals(120.995, frames.timeAt(59L))
		listener.frame(120_995_000L, C.TIME_UNSET)
		assertEquals(121.037, frames.timeAt(60L))
		assertEquals(listOf(120_995_000L, 121_037_000L), seen)
	}

	@Test
	fun redrawAfterSeekLeavesTheClockEmptyUntilTheFirstRealRelease() {
		frames.reset()
		frames.listener.frame(7_500_000L, C.TIME_UNSET)
		assertNull(frames.timeAt(90L))
		frames.listener.frame(2_002_000L, 100L)
		assertNull(frames.timeAt(99L))
		assertEquals(2.002, frames.timeAt(100L))
		assertEquals(listOf(2_002_000L), seen)
	}

	@Test
	fun preparationStillGetsTheNextPictureBeforeThePlaybackClockDoes() {
		val outgoing = frames.listener
		outgoing.frame(7_549_000L, 10L)
		frames.reset()
		frames.listener.frame(2_002_000L, 100L)
		outgoing.frame(7_590_000L, 50L)

		assertEquals(listOf(7_549_000L, 2_002_000L), seen)
		assertNull(frames.timeAt(99L))
		assertEquals(2.002, frames.timeAt(100L))
	}
}
