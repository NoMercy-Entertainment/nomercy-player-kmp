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
import androidx.media3.common.TrackGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.PlaceholderDataSource
import androidx.media3.exoplayer.source.chunk.Chunk
import androidx.media3.exoplayer.source.chunk.MediaChunkIterator
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val STEP_MS = 100
private const val FAST_BYTES_PER_STEP = 250_000
private const val SLOW_BYTES_PER_STEP = 3_125
private const val PIECE_SECONDS = 6L

/** A playlist with three variants on a line that starts fast and drops to 250 kbit/s. */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LineTrackSelectionTest {
	private var nowMs: Long = 0L
	private val source: DataSource = PlaceholderDataSource.INSTANCE
	private val request: DataSpec = DataSpec.Builder().setUri("https://example.com/piece.m4s").build()
	private val meter: LineMeter =
		LineMeter(
			average =
				DefaultBandwidthMeter
					.Builder(ApplicationProvider.getApplicationContext())
					.setInitialBitrateEstimate(40_000_000L)
					.build(),
			startBitrateLimit = { 5_000_000 },
			nowMs = { nowMs },
		)
	private val small: Format = variant(1_000_000)
	private val middle: Format = variant(4_000_000)
	private val large: Format = variant(20_000_000)
	private val selection = LineTrackSelection(TrackGroup(small, middle, large), intArrayOf(0, 1, 2), meter, meter)

	private fun variant(bitrate: Int): Format =
		Format
			.Builder()
			.setId("$bitrate")
			.setAverageBitrate(bitrate)
			.build()

	private fun load(
		bytesPerStep: Int,
		forMs: Int,
	) {
		meter.onTransferStart(source, request, true)
		repeat(forMs / STEP_MS) {
			nowMs += STEP_MS
			meter.onBytesTransferred(source, request, true, bytesPerStep)
		}
	}

	private fun finishLoad() = meter.onTransferEnd(source, request, true)

	private fun letsGoOf(
		format: Format,
		secondsAhead: Long,
	): Boolean {
		val startUs: Long = secondsAhead * C.MICROS_PER_SECOND
		val endUs: Long = startUs + PIECE_SECONDS * C.MICROS_PER_SECOND
		val piece =
			object : Chunk(source, request, C.DATA_TYPE_MEDIA, format, C.SELECTION_REASON_ADAPTIVE, null, startUs, endUs) {
				override fun load() = Unit

				override fun cancelLoad() = Unit
			}
		return selection.shouldCancelChunkLoad(0L, piece, emptyList())
	}

	@Test
	fun theFirstVariantFitsTheStartLimitAndNotTheUnmeasuredGuess() {
		val iterators: Array<MediaChunkIterator> = Array(selection.length()) { MediaChunkIterator.EMPTY }
		selection.updateSelectedTrack(0L, 0L, C.TIME_UNSET, emptyList(), iterators)

		assertEquals(middle, selection.selectedFormat)
	}

	@Test
	fun aDropIsTheEstimateWhileThePieceStillLoads() {
		load(FAST_BYTES_PER_STEP, forMs = 3_000)
		finishLoad()
		assertEquals(20_000_000L, meter.bitrateEstimate)

		load(SLOW_BYTES_PER_STEP, forMs = 1_500)
		assertEquals(250_000L, meter.bitrateEstimate)
	}

	@Test
	fun aPieceThatComesTooLateIsLetGoOnlyWhenASmallerVariantCanReplaceIt() {
		load(FAST_BYTES_PER_STEP, forMs = 3_000)
		assertFalse(letsGoOf(middle, secondsAhead = 10L), "a fast line")
		finishLoad()

		load(SLOW_BYTES_PER_STEP, forMs = 1_500)
		assertTrue(letsGoOf(middle, secondsAhead = 10L), "a slow line")
		assertFalse(letsGoOf(small, secondsAhead = 10L), "the smallest variant")
		assertFalse(letsGoOf(middle, secondsAhead = 40L), "enough is ready")
	}

	// A resume lands inside a piece, so nothing is ready before it. Letting go of it there on a fast
	// line only loads the same variant again, for ever.
	@Test
	fun thePieceThatHoldsTheResumePointIsKeptWhenTheLineCarriesItsVariant() {
		load(FAST_BYTES_PER_STEP, forMs = 3_000)

		assertFalse(letsGoOf(middle, secondsAhead = -1L))
	}
}
