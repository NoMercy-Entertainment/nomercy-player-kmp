// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.media3.exoplayer.source.chunk.BaseMediaChunkIterator
import androidx.media3.exoplayer.source.chunk.MediaChunkIterator
import androidx.media3.exoplayer.upstream.BandwidthMeter
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.FallbackOptions
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.LoadErrorInfo
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
internal class KnownRenditionRecoveryAndroidTest : LineSelectionRig() {
	// quality/defer-drop
	@Test
	fun aShortSlowdownKeepsThePictureWhileThereIsEnoughVideoAhead() {
		measure(5_000_000)
		assertEquals(high, select(emptyList()))
		measure(1_500_000)
		assertEquals(high, select(queue(high)))
		assertEquals(medium, select(queue(high).take(1)))
	}

	// quality/exclusion
	@Test
	fun theFailedRenditionReturnsOnlyAfterItsExclusionExpires() {
		measure(5_000_000)
		assertEquals(high, select(emptyList()))
		val exclusionMs = 10_000L
		assertTrue(adaptive.excludeTrack(adaptive.selectedIndex, exclusionMs))
		assertEquals(medium, select(emptyList()))
		ShadowSystemClock.advanceBy(Duration.ofMillis(exclusionMs - 1))
		assertEquals(medium, select(queue(medium)))
		ShadowSystemClock.advanceBy(Duration.ofMillis(2))
		assertEquals(high, select(queue(medium)))
	}

	// quality/first-byte
	@Test
	fun aSlowFirstByteLeavesTimeOnlyForTheSmallestOpeningPicture() {
		measure(5_000_000)
		assertEquals(high, openingAfter(0L))
		assertEquals(low, openingAfter(2_500_000L))
	}

	private fun openingAfter(waitUs: Long): Format {
		val measured =
			object : BandwidthMeter by meter {
				override fun getTimeToFirstByteEstimateUs(): Long = waitUs
			}
		val opening = LineTrackSelection(group, intArrayOf(0, 1, 2), measured, meter)
		val iterators =
			Array<MediaChunkIterator>(opening.length()) {
				object : BaseMediaChunkIterator(0L, 0L) {
					override fun getChunkStartTimeUs(): Long = 0L

					override fun getChunkEndTimeUs(): Long = 3_200_000L

					override fun getDataSpec(): DataSpec = request
				}
			}
		opening.updateSelectedTrack(0L, 0L, C.TIME_UNSET, emptyList(), iterators)
		return opening.selectedFormat
	}

	// quality/failed-level
	@Test
	fun exhaustedSegmentRetriesSendPlaybackToAnotherPlayableRendition() {
		val policy = PendingSegmentRetryPolicy(pieces = PieceState().apply { canPlay = true })
		measure(5_000_000)
		assertEquals(high, select(emptyList()))
		val failure = InvalidResponseCodeException(500, null, null, emptyMap(), request, byteArrayOf())
		val load = MediaLoadData(C.DATA_TYPE_MEDIA, C.TRACK_TYPE_VIDEO, high, C.SELECTION_REASON_ADAPTIVE, null, 0L, 3200L)
		val event = LoadEventInfo(1L, request, 0L)
		val exhausted =
			(1..10)
				.map { attempt -> LoadErrorInfo(event, load, failure, attempt) }
				.first { policy.getRetryDelayMsFor(it) == C.TIME_UNSET }
		assertTrue(exhausted.errorCount > 1)
		val options = FallbackOptions(1, 0, adaptive.length(), 0)
		val fallback = assertNotNull(policy.getFallbackSelectionFor(options, exhausted))
		assertEquals(LoadErrorHandlingPolicy.FALLBACK_TYPE_TRACK, fallback.type)
		assertTrue(adaptive.excludeTrack(adaptive.selectedIndex, fallback.exclusionDurationMs))
		assertEquals(medium, select(emptyList()))
	}
}
