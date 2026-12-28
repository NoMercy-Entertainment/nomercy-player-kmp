// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import android.content.Context
import android.os.Handler
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.TrackGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.source.chunk.Chunk
import androidx.media3.exoplayer.source.chunk.MediaChunk
import androidx.media3.exoplayer.trackselection.AdaptiveTrackSelection
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.upstream.BandwidthMeter
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import com.google.common.collect.ImmutableList

private const val USABLE_SHARE = AdaptiveTrackSelection.DEFAULT_BANDWIDTH_FRACTION

/** With this much ready ExoPlayer keeps the same variant, so stopping a piece would only repeat it. */
private const val KEEPS_VARIANT_US = AdaptiveTrackSelection.DEFAULT_MAX_DURATION_FOR_QUALITY_DECREASE_MS * 1_000L

/** Starts at [startBitrateLimit], and follows a line that drops while a piece is still loading. */
@OptIn(UnstableApi::class)
internal class LineMeter(
	private val average: DefaultBandwidthMeter,
	private val startBitrateLimit: () -> Int,
	private val nowMs: () -> Long = SystemClock::elapsedRealtime,
) : BandwidthMeter,
	TransferListener {
	private val line = LineRate()

	@Synchronized
	override fun getBitrateEstimate(): Long {
		val measured: Long = line.bitrate ?: return (startBitrateLimit() / USABLE_SHARE).toLong()
		return minOf(measured, average.bitrateEstimate)
	}

	@Synchronized
	fun isTooSlowFor(piece: LoadingPiece): Boolean = line.isTooSlowFor(piece, nowMs())

	override fun getTimeToFirstByteEstimateUs(): Long = average.timeToFirstByteEstimateUs

	override fun getTransferListener(): TransferListener = this

	override fun addEventListener(
		eventHandler: Handler,
		eventListener: BandwidthMeter.EventListener,
	): Unit = average.addEventListener(eventHandler, eventListener)

	override fun removeEventListener(eventListener: BandwidthMeter.EventListener): Unit =
		average.removeEventListener(eventListener)

	override fun onTransferInitializing(
		source: DataSource,
		dataSpec: DataSpec,
		isNetwork: Boolean,
	): Unit = average.onTransferInitializing(source, dataSpec, isNetwork)

	@Synchronized
	override fun onTransferStart(
		source: DataSource,
		dataSpec: DataSpec,
		isNetwork: Boolean,
	) {
		average.onTransferStart(source, dataSpec, isNetwork)
		if (isNetwork) line.started(nowMs())
	}

	@Synchronized
	override fun onBytesTransferred(
		source: DataSource,
		dataSpec: DataSpec,
		isNetwork: Boolean,
		bytesTransferred: Int,
	) {
		average.onBytesTransferred(source, dataSpec, isNetwork, bytesTransferred)
		if (isNetwork) line.received(bytesTransferred, nowMs())
	}

	@Synchronized
	override fun onTransferEnd(
		source: DataSource,
		dataSpec: DataSpec,
		isNetwork: Boolean,
	) {
		average.onTransferEnd(source, dataSpec, isNetwork)
		if (isNetwork) line.ended()
	}
}

/** Chooses variants by one [meter], which the engine has to use as well. */
@OptIn(UnstableApi::class)
internal class LineTrackSelector(
	context: Context,
	val meter: LineMeter,
) : DefaultTrackSelector(context, LineTrackSelectionFactory(meter))

/** Lets go of a piece that would come in too late, so a smaller variant fills the buffer in time. */
@OptIn(UnstableApi::class)
internal class LineTrackSelectionFactory(
	private val meter: LineMeter,
) : AdaptiveTrackSelection.Factory() {
	override fun createAdaptiveTrackSelection(
		group: TrackGroup,
		tracks: IntArray,
		type: Int,
		bandwidthMeter: BandwidthMeter,
		adaptationCheckpoints: ImmutableList<AdaptiveTrackSelection.AdaptationCheckpoint>,
	): AdaptiveTrackSelection = LineTrackSelection(group, tracks, bandwidthMeter, meter)
}

@OptIn(UnstableApi::class)
internal class LineTrackSelection(
	group: TrackGroup,
	tracks: IntArray,
	bandwidthMeter: BandwidthMeter,
	private val meter: LineMeter,
) : AdaptiveTrackSelection(group, tracks, bandwidthMeter) {
	override fun shouldCancelChunkLoad(
		playbackPositionUs: Long,
		loadingChunk: Chunk,
		queue: List<MediaChunk>,
	): Boolean {
		val aheadUs: Long = loadingChunk.startTimeUs - playbackPositionUs
		val canStepDown: Boolean = aheadUs < KEEPS_VARIANT_US && hasSmallerThan(loadingChunk.trackFormat)
		return canStepDown && meter.isTooSlowFor(pieceOf(loadingChunk, aheadUs))
	}

	private fun hasSmallerThan(format: Format): Boolean = (0 until length()).any { getFormat(it).bitrate < format.bitrate }

	private fun pieceOf(
		chunk: Chunk,
		aheadUs: Long,
	): LoadingPiece =
		LoadingPiece(
			bitrate = chunk.trackFormat.bitrate,
			durationSeconds = (chunk.endTimeUs - chunk.startTimeUs) / C.MICROS_PER_SECOND.toDouble(),
			bufferedAheadSeconds = aheadUs.coerceAtLeast(0L) / C.MICROS_PER_SECOND.toDouble(),
			loadedBytes = chunk.bytesLoaded(),
		)
}
