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
import androidx.media3.common.MimeTypes
import androidx.media3.common.Timeline
import androidx.media3.common.TrackGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.PlaceholderDataSource
import androidx.media3.exoplayer.source.MediaSource.MediaPeriodId
import androidx.media3.exoplayer.source.chunk.Chunk
import androidx.media3.exoplayer.source.chunk.MediaChunk
import androidx.media3.exoplayer.source.chunk.MediaChunkIterator
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

private const val STEP_MS = 100
private const val FAST_BYTES_PER_STEP = 250_000
private const val SLOW_BYTES_PER_STEP = 3_125
private const val PIECE_SECONDS = 6L
private const val PIECE_US = 3_200_000L

/** A playlist with three variants on a line that starts fast and drops to 250 kbit/s. */
@OptIn(UnstableApi::class)
internal abstract class LineSelectionRig {
	protected var nowMs: Long = 0L
	protected val source: DataSource = PlaceholderDataSource.INSTANCE
	protected val request: DataSpec = DataSpec.Builder().setUri("https://example.com/piece.m4s").build()
	protected val meter: LineMeter =
		LineMeter(
			average =
				DefaultBandwidthMeter
					.Builder(ApplicationProvider.getApplicationContext())
					.setInitialBitrateEstimate(40_000_000L)
					.build(),
			startBitrateLimit = { 5_000_000 },
			nowMs = { nowMs },
		)
	protected val small: Format = variant(1_000_000)
	protected val middle: Format = variant(4_000_000)
	protected val large: Format = variant(20_000_000)
	protected val selection = LineTrackSelection(TrackGroup(small, middle, large), intArrayOf(0, 1, 2), meter, meter)
	protected val low: Format = variant(580_000, 360)
	protected val medium: Format = variant(1_200_000, 540)
	protected val high: Format = variant(2_390_000, 720)
	protected val group = TrackGroup(low, medium, high)
	protected var metered: Boolean = false
	protected val adaptive = LineTrackSelection(group, intArrayOf(0, 1, 2), meter, meter) { metered }

	private fun variant(
		bitrate: Int,
		height: Int = 0,
	): Format =
		Format
			.Builder()
			.setId("$bitrate")
			.setSampleMimeType(MimeTypes.VIDEO_H264)
			.setCodecs("avc1.640028")
			.setWidth(height * 16 / 9)
			.setHeight(height)
			.setAverageBitrate(bitrate)
			.build()

	protected fun load(
		bytesPerStep: Int,
		forMs: Int,
	) {
		meter.onTransferStart(source, request, true)
		repeat(forMs / STEP_MS) {
			nowMs += STEP_MS
			meter.onBytesTransferred(source, request, true, bytesPerStep)
		}
	}

	protected fun finishLoad() = meter.onTransferEnd(source, request, true)

	protected fun measure(bitrate: Int) {
		load(bitrate / 80, forMs = 3_000)
		finishLoad()
	}

	/** A loaded HLS piece holds the variant as the playlist names it: no sample type, so it never equals the choice. */
	private fun inPlaylist(format: Format): Format =
		Format
			.Builder()
			.setId(format.id)
			.setContainerMimeType(MimeTypes.APPLICATION_M3U8)
			.setCodecs(format.codecs)
			.setWidth(format.width)
			.setHeight(format.height)
			.setAverageBitrate(format.averageBitrate)
			.build()

	protected fun queue(
		format: Format,
		completed: Boolean = true,
	): List<MediaChunk> =
		List(6) { index ->
			val start: Long = index * PIECE_US
			val reason: Int = C.SELECTION_REASON_ADAPTIVE
			val listed: Format = inPlaylist(format)
			object : MediaChunk(source, request, listed, reason, null, start, start + PIECE_US, index.toLong()) {
				override fun load() = Unit

				override fun cancelLoad() = Unit

				override fun isLoadCompleted(): Boolean = completed
			}
		}

	protected fun select(
		pieces: List<MediaChunk>,
		availableUs: Long = C.TIME_UNSET,
	): Format {
		val iterators: Array<MediaChunkIterator> = Array(adaptive.length()) { MediaChunkIterator.EMPTY }
		adaptive.updateSelectedTrack(0L, pieces.size * PIECE_US, availableUs, pieces, iterators)
		return adaptive.selectedFormat
	}
}

@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
internal class LineTrackSelectionTest : LineSelectionRig() {
	// quality/no-upgrade, quality/wait-to-upgrade
	@Test
	fun theSameSpeedReaches720pOnlyOnceEnoughVideoIsBuffered() {
		measure(3_280_000)
		assertEquals(medium, select(emptyList()))
		assertEquals(medium, select(queue(medium).take(1)))
		assertEquals(high, select(queue(medium).take(3)))
	}

	@Test
	fun aFasterLineReplacesOnlyOnceUntilADropAndCooldown() {
		measure(900_000)
		assertEquals(low, select(emptyList()))
		val pieces: List<MediaChunk> = queue(low)
		measure(3_280_000)
		assertEquals(2, adaptive.evaluateQueueSize(0L, pieces))
		nowMs += 24_000
		assertEquals(pieces.size, adaptive.evaluateQueueSize(0L, pieces))
		assertEquals(high, select(pieces.take(2)))
		adaptive.evaluateQueueSize(0L, queue(high))
		measure(250_000)
		assertEquals(low, select(queue(high).take(1)))
		repeat(5) {
			measure(3_280_000)
			select(queue(low).take(1))
		}
		assertEquals(2, adaptive.evaluateQueueSize(0L, queue(low)))
	}

	@Test
	fun aSteadyLineKeepsTheQualityItStartedWith() {
		measure(3_050_000)
		assertEquals(high, select(queue(high).take(1)))
	}

	// quality/fast-replace
	@Test
	fun theLowPiecesAreReplacedBeforeABetterNextPieceHidesThem() {
		measure(680_000)
		assertEquals(low, select(queue(low)))
		repeat(6) {
			measure(3_280_000)
			val pieces: List<MediaChunk> = queue(low)
			val kept = adaptive.evaluateQueueSize(0L, pieces)
			if (kept < pieces.size) {
				assertEquals(2, kept)
				val retained = pieces.take(kept)
				val next = select(retained)
				assertEquals(high, next)
				val rebuilt = retained + queue(next).drop(kept)
				assertEquals(listOf(360, 360, 720, 720, 720, 720), rebuilt.map { it.trackFormat.height })
				assertEquals(rebuilt.size, adaptive.evaluateQueueSize(0L, rebuilt))
				return
			}
			assertEquals(low, select(pieces), "a better piece came behind the low ones")
		}
		fail("the low pieces stayed")
	}

	@Test
	fun aWaveringLineDoesNotKeepSwitching() {
		measure(2_770_000)
		var current: Format = select(emptyList())
		val heights: List<Int> =
			listOf(2_770_000, 2_790_000, 2_770_000, 2_790_000).map { rate ->
				measure(rate)
				current = select(queue(current))
				current.height
			}
		assertEquals(listOf(540, 720, 720, 720), heights)
	}

	@Test
	fun aViewerPickKeepsAllPieces() {
		val factory = LineTrackSelectionFactory(meter) { false }
		val pick = arrayOf(ExoTrackSelection.Definition(group, 0))
		val fixed = requireNotNull(factory.createTrackSelections(pick, meter, MediaPeriodId("film"), Timeline.EMPTY).single())
		measure(3_280_000)
		val pieces: List<MediaChunk> = queue(low)
		assertEquals(pieces.size, fixed.evaluateQueueSize(0L, pieces))
		assertEquals(low, fixed.selectedFormat)
	}

	@Test
	fun aMeteredLineClimbsWithoutReplacingAnything() {
		metered = true
		measure(3_280_000)
		val pieces: List<MediaChunk> = queue(low)
		assertEquals(high, select(pieces))
		assertEquals(pieces.size, adaptive.evaluateQueueSize(0L, pieces))
	}

	@Test
	fun liveKeepsAllPieces() {
		measure(3_280_000)
		val pieces: List<MediaChunk> = queue(low)
		select(pieces, availableUs = 30_000_000L)
		assertEquals(pieces.size, adaptive.evaluateQueueSize(0L, pieces))
	}
}

@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
internal class LinePieceCancellationTest : LineSelectionRig() {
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
	fun onlyTheSlowCurrentPieceRestartsAndTheNextSelectionUsesTheMeasurement() {
		var restarts = 0
		val start = LineStart { restarts++ }

		fun fresh() = LineTrackSelection(group, intArrayOf(0, 1, 2), meter, meter, { start })

		val first = fresh()
		val pieces = queue(high, completed = false)
		load(FAST_BYTES_PER_STEP, forMs = 1_500)
		assertFalse(first.shouldCancelChunkLoad(0L, pieces.first(), pieces.take(1)))
		assertEquals(0, restarts)
		finishLoad()
		load(10_200, forMs = 1_500)
		assertTrue(first.shouldCancelChunkLoad(0L, pieces.first(), pieces.take(1)))
		assertEquals(1, restarts)
		finishLoad()

		val next = fresh()
		val iterators = Array(next.length()) { MediaChunkIterator.EMPTY }
		next.updateSelectedTrack(0L, 0L, C.TIME_UNSET, emptyList(), iterators)
		assertEquals(low, next.selectedFormat)
		assertFalse(next.shouldCancelChunkLoad(0L, pieces.first(), pieces.take(1)))
		assertTrue(next.shouldCancelChunkLoad(PIECE_US, pieces[1], pieces.take(2)))
		assertEquals(1, restarts)
	}

	@Test
	fun retryingTheSamePieceCannotCancelItAgainEvenAfterALaterPiece() {
		load(SLOW_BYTES_PER_STEP, forMs = 1_500)
		assertTrue(letsGoOf(middle, secondsAhead = 0L))
		assertFalse(letsGoOf(middle, secondsAhead = 0L))
		assertTrue(letsGoOf(middle, secondsAhead = PIECE_SECONDS))
		assertFalse(letsGoOf(middle, secondsAhead = 0L))
	}

	@Test
	fun onlyACompletedSmallerPieceAllowsAnotherCancellationAtThatPosition() {
		load(SLOW_BYTES_PER_STEP, forMs = 1_500)
		assertTrue(letsGoOf(middle, secondsAhead = 0L))
		val iterators = Array(selection.length()) { MediaChunkIterator.EMPTY }
		selection.updateSelectedTrack(0L, PIECE_US, C.TIME_UNSET, queue(middle).take(1), iterators)
		assertFalse(letsGoOf(middle, secondsAhead = 0L))
		selection.updateSelectedTrack(0L, PIECE_US, C.TIME_UNSET, queue(small).take(1), iterators)
		assertTrue(letsGoOf(middle, secondsAhead = 0L))
	}

	@Test
	fun aNewPieceEndsTheSlowEstimateAlsoWhenItsDownloadWasNotSeen() {
		measure(3_280_000)
		val loaded: List<MediaChunk> = queue(low)
		select(loaded)
		meter.replaceAt(100_000L)
		select(loaded)
		assertEquals(100_000.0, meter.sample(6.4, 3.2).bandwidth)
		select(queue(low))
		assertEquals(3_280_000.0, meter.sample(6.4, 3.2).bandwidth, 50_000.0)
	}

	@Test
	fun theWaveringProfileStaysWithinFourSwitches() {
		var current: Format = low
		val heights = mutableListOf(current.height)
		repeat(12) {
			for (bytesPerSecond in listOf(125_000, 195_000)) {
				repeat(2) {
					load(bytesPerSecond / 10, forMs = 2_000)
					finishLoad()
					current = select(queue(current).take(2))
					heights += current.height
				}
			}
		}
		val switches: Int = heights.zipWithNext().count { (before, after) -> before != after }
		assertTrue(switches <= 4, heights.toString())
		assertTrue(heights.all { it in 360..540 })
		assertEquals(1_560_000.0, meter.sample(6.4, 3.2).latest)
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
