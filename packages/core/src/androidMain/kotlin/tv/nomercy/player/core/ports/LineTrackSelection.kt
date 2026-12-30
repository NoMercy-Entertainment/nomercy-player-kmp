// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Handler
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.TrackGroup
import androidx.media3.common.util.Clock
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.RendererCapabilities
import androidx.media3.exoplayer.source.TrackGroupArray
import androidx.media3.exoplayer.source.chunk.Chunk
import androidx.media3.exoplayer.source.chunk.MediaChunk
import androidx.media3.exoplayer.source.chunk.MediaChunkIterator
import androidx.media3.exoplayer.trackselection.AdaptiveTrackSelection
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.exoplayer.trackselection.TrackSelection
import androidx.media3.exoplayer.upstream.BandwidthMeter
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import com.google.common.collect.ImmutableList
import tv.nomercy.player.core.device.PlayableSource
import tv.nomercy.player.core.device.VariantCodecs
import java.util.WeakHashMap

/** Never abort a download with this much playback still in reserve. */
private const val KEEPS_VARIANT_US = AdaptiveTrackSelection.DEFAULT_MAX_DURATION_FOR_QUALITY_DECREASE_MS * 1_000L
private const val NO_FIXED_HOLD_MS = Long.MAX_VALUE / 1_000L

@OptIn(UnstableApi::class)
private val REFUSED: Int = RendererCapabilities.create(C.FORMAT_UNSUPPORTED_SUBTYPE)

/** Media3 starts a transfer when the answer comes in, so the wait for the first byte is not in it. */
private class PieceTransfer(
	val startMs: Long,
) {
	var bytes = 0L
	var endMs = 0L
}

/** Starts at [startBitrateLimit], and follows a line that drops while a piece is still loading. */
@OptIn(UnstableApi::class)
internal class LineMeter(
	private val average: DefaultBandwidthMeter,
	private val startBitrateLimit: () -> Int,
	val nowMs: () -> Long = SystemClock::elapsedRealtime,
) : BandwidthMeter,
	TransferListener {
	private var line = LineRate()
	private var rates = PieceRates()
	private var lastEstimate = average.bitrateEstimate
	private var networkEstimate: Long? = null
	private val transfers = mutableMapOf<DataSource, PieceTransfer>()
	private val finished = WeakHashMap<Uri, PieceTransfer>()
	private var replacementRate: Long? = null
	private var confirmed: MediaChunk? = null

	// Media3 updates its average at transfer end. A change between transfers resets the network.
	private fun checkNetwork() {
		val estimate = average.bitrateEstimate
		if (lastEstimate == estimate) return
		lastEstimate = estimate
		networkEstimate = estimate
		line = LineRate()
		rates = PieceRates()
		replacementRate = null
		finished.clear()
		transfers.clear()
	}

	private fun estimate(): Long? {
		checkNetwork()
		val measured = replacementRate ?: rates.bandwidth?.toLong() ?: line.estimate(lastEstimate)
		return measured ?: networkEstimate?.coerceAtMost(startBitrateLimit().toLong())
	}

	@Synchronized
	override fun getBitrateEstimate(): Long = estimate() ?: (startBitrateLimit() / BANDWIDTH_SHARE_TO_MOVE_UP).toLong()

	// A transfer also ends on cancellation. Only a completed video chunk can confirm its sample.
	@Synchronized
	fun completed(piece: MediaChunk) {
		if (piece === confirmed) return
		confirmed = piece
		replacementRate = null
		val transfer: PieceTransfer = finished.remove(piece.dataSpec.uri) ?: return
		rates.record(transfer.bytes, transfer.endMs - transfer.startMs)
	}

	@Synchronized
	fun sample(
		seconds: Double,
		duration: Double,
	): BufferSample =
		BufferSample(
			seconds,
			duration,
			average.timeToFirstByteEstimateUs.coerceAtLeast(0L).seconds(),
			estimate()?.toDouble() ?: 0.0,
			rates.latest ?: line.bitrate?.toDouble(),
		)

	@Synchronized
	fun slowRateFor(piece: LoadingPiece): Long? = line.slowRateFor(piece, nowMs())

	@Synchronized
	fun replaceAt(rate: Long) {
		replacementRate = rate
	}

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
		checkNetwork()
		average.onTransferStart(source, dataSpec, isNetwork)
		if (!isNetwork) return
		val now: Long = nowMs()
		transfers[source] = PieceTransfer(now)
		line.started(now)
	}

	@Synchronized
	override fun onBytesTransferred(
		source: DataSource,
		dataSpec: DataSpec,
		isNetwork: Boolean,
		bytesTransferred: Int,
	) {
		average.onBytesTransferred(source, dataSpec, isNetwork, bytesTransferred)
		if (!isNetwork) return
		transfers[source]?.let { transfer -> transfer.bytes += bytesTransferred }
		line.received(bytesTransferred, nowMs())
	}

	@Synchronized
	override fun onTransferEnd(
		source: DataSource,
		dataSpec: DataSpec,
		isNetwork: Boolean,
	) {
		checkNetwork()
		average.onTransferEnd(source, dataSpec, isNetwork)
		lastEstimate = average.bitrateEstimate
		if (!isNetwork) return
		line.ended()
		val transfer = transfers.remove(source) ?: return
		transfer.endMs = nowMs()
		finished[dataSpec.uri] = transfer
	}
}

/** Chooses variants by one [meter], which the engine has to use as well. */
@OptIn(UnstableApi::class)
internal class LineTrackSelector(
	private val application: Context,
	val meter: LineMeter,
	private val codecs: VariantCodecs,
	val factory: LineTrackSelectionFactory = LineTrackSelectionFactory(meter) { application.isMetered() },
) : DefaultTrackSelector(application, factory) {
	/** One per engine: an engine that prepares the next url reads another playlist. */
	val offered = OfferedVariants()

	/** The engine holds the url already, and the device may have changed since: other variants may play now. */
	fun chooseAgain(sources: List<PlayableSource>) {
		if (offered.sources == sources) return
		offered.choose(sources)
		invalidate()
	}

	// A copy: the menu of the viewer reads the first one, and a pick is applied after this.
	override fun selectAllTracks(
		mappedTrackInfo: MappedTrackInfo,
		rendererFormatSupports: Array<Array<IntArray>>,
		rendererMixedMimeTypeAdaptationSupports: IntArray,
		params: Parameters,
	): Array<ExoTrackSelection.Definition?> {
		val supports: Array<Array<IntArray>> = withoutRefused(mappedTrackInfo, rendererFormatSupports)
		val wishes: Parameters = withBestCodec(params, playableVideo(mappedTrackInfo, supports))
		return super.selectAllTracks(mappedTrackInfo, supports, rendererMixedMimeTypeAdaptationSupports, wishes)
	}

	// Media3 puts the codec before the size of the picture, so it only gets the codec that has the best picture.
	private fun withBestCodec(
		params: Parameters,
		variants: List<Format>,
	): Parameters = params.buildUpon().setPreferredVideoMimeType(codecs.best(variants, boxHeight(params))).build()

	/** The shorter side, because a phone held upright is turned for a film. */
	private fun boxHeight(params: Parameters): Int {
		if (!params.isViewportSizeLimitedByPhysicalDisplaySize) return minOf(params.viewportWidth, params.viewportHeight)
		return pictureBoxOf(application, view = null).let { screen -> minOf(screen.width, screen.height) }
	}

	private fun playableVideo(
		tracks: MappedTrackInfo,
		supports: Array<Array<IntArray>>,
	): List<Format> =
		(0 until tracks.rendererCount).filter { tracks.getRendererType(it) == C.TRACK_TYPE_VIDEO }.flatMap { renderer ->
			val groups: TrackGroupArray = tracks.getTrackGroups(renderer)
			(0 until groups.length).flatMap { group -> playable(groups[group], supports[renderer][group]) }
		}

	private fun playable(
		group: TrackGroup,
		supports: IntArray,
	): List<Format> =
		(0 until group.length)
			.filter { track -> RendererCapabilities.isFormatSupported(supports[track], false) }
			.map(group::getFormat)

	private fun withoutRefused(
		tracks: MappedTrackInfo,
		supports: Array<Array<IntArray>>,
	): Array<Array<IntArray>> =
		Array(supports.size) { renderer ->
			val isVideo: Boolean = renderer < tracks.rendererCount && tracks.getRendererType(renderer) == C.TRACK_TYPE_VIDEO
			if (isVideo) withoutRefused(tracks.getTrackGroups(renderer), supports[renderer]) else supports[renderer]
		}

	private fun withoutRefused(
		groups: TrackGroupArray,
		supports: Array<IntArray>,
	): Array<IntArray> =
		Array(supports.size) { group ->
			IntArray(supports[group].size) { track ->
				if (offered.isRefused(groups[group].getFormat(track).id)) REFUSED else supports[group][track]
			}
		}
}

private fun Context.isMetered(): Boolean {
	val permission: Int = checkCallingOrSelfPermission(Manifest.permission.ACCESS_NETWORK_STATE)
	if (permission != PackageManager.PERMISSION_GRANTED) return true
	return getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered ?: true
}

private fun Long.seconds(): Double = this / C.MICROS_PER_SECOND.toDouble()

// A loaded HLS piece holds the variant as the playlist lists it, without a sample type. The choices of a
// selection have one, so the two are never equal.
@OptIn(UnstableApi::class)
private fun Format.isSameVariant(other: Format?): Boolean = this == other || (id != null && id == other?.id)

@OptIn(UnstableApi::class)
private fun Format.videoType(): String? = sampleMimeType ?: MimeTypes.getVideoMediaMimeType(codecs)

internal class LineStart(
	private val restart: (LineStart) -> Unit = {},
) {
	private val cancellations = PieceCancellations()
	private var restarted = false

	fun completed(
		startUs: Long,
		bitrate: Int,
	): Unit = cancellations.completed(startUs, bitrate)

	fun cancel(
		startUs: Long,
		bitrate: Int,
		neededNow: Boolean,
	): Boolean {
		if (!cancellations.allow(startUs, bitrate)) return false
		if (neededNow && !restarted) {
			restarted = true
			restart(this)
		}
		return true
	}
}

@OptIn(UnstableApi::class)
internal class LineTrackSelectionFactory(
	private val meter: LineMeter,
	private val metered: () -> Boolean,
) : AdaptiveTrackSelection.Factory() {
	@Volatile var start = LineStart()

	override fun createAdaptiveTrackSelection(
		group: TrackGroup,
		tracks: IntArray,
		type: Int,
		bandwidthMeter: BandwidthMeter,
		adaptationCheckpoints: ImmutableList<AdaptiveTrackSelection.AdaptationCheckpoint>,
	): AdaptiveTrackSelection = LineTrackSelection(group, tracks, bandwidthMeter, meter, { start }, metered)
}

@OptIn(UnstableApi::class)
internal class LineTrackSelection(
	group: TrackGroup,
	tracks: IntArray,
	bandwidthMeter: BandwidthMeter,
	private val meter: LineMeter,
	private val start: () -> LineStart = lazy { LineStart() }::value,
	private val metered: () -> Boolean = { false },
) : AdaptiveTrackSelection(
		group,
		tracks,
		TrackSelection.TYPE_UNSET,
		bandwidthMeter,
		0L,
		NO_FIXED_HOLD_MS,
		0L,
		Int.MAX_VALUE,
		Int.MAX_VALUE,
		1f,
		DEFAULT_BUFFERED_FRACTION_TO_LIVE_EDGE_FOR_QUALITY_INCREASE,
		emptyList(),
		Clock.DEFAULT,
	) {
	private var speed: Double = 1.0
	private var onDemand: Boolean = false
	private var current: Format? = null
	private var up: Double = BANDWIDTH_SHARE_TO_MOVE_UP
	private var stay: Double = BANDWIDTH_SHARE_TO_MOVE_UP
	private var candidate: Format? = null
	private var budget: Long = 0L
	private val replacements = BufferReplacements()
	private var deferredTail: MediaChunk? = null

	override fun onPlaybackSpeed(playbackSpeed: Float) {
		super.onPlaybackSpeed(playbackSpeed)
		speed = playbackSpeed.toDouble().coerceAtLeast(1.0)
	}

	override fun updateSelectedTrack(
		playbackPositionUs: Long,
		bufferedDurationUs: Long,
		availableDurationUs: Long,
		queue: List<MediaChunk>,
		mediaChunkIterators: Array<MediaChunkIterator>,
	) {
		val last: MediaChunk? = queue.lastOrNull()
		if (last?.isLoadCompleted == true) finished(last)
		onDemand = availableDurationUs == C.TIME_UNSET
		current = last?.trackFormat ?: current
		val sample: BufferSample = meter.sample(bufferedDurationUs.seconds() / speed, last?.durationSeconds() ?: 0.0)
		up = if (sample.latest == null) BANDWIDTH_SHARE_TO_MOVE_UP else bandwidthShareToMoveUp(sample.seconds)
		if (last != null && last === deferredTail) up = 0.0
		stay =
			when {
				sample.latest == null -> up
				!onDemand || last == null -> BANDWIDTH_SHARE_TO_STAY
				else -> bandwidthShareToStay(sample, last.trackFormat.bitrate)
			}
		super.updateSelectedTrack(playbackPositionUs, bufferedDurationUs, availableDurationUs, queue, mediaChunkIterators)
		current = selectedFormat
	}

	// Media3 looks at the queue before it picks the next piece. Counted only at the pick, a faster line
	// gives a better next piece and leaves the low ones before it in the queue.
	private fun finished(piece: MediaChunk) {
		replacements.observe(piece.trackFormat.height)
		start().completed(piece.startTimeUs, piece.trackFormat.bitrate)
		meter.completed(piece)
	}

	// Media3 already charged playback speed and first-byte time. Only the current rung may spend the reserve.
	override fun canSelectFormat(
		format: Format,
		trackBitrate: Int,
		effectiveBitrate: Long,
	): Boolean {
		val share: Double =
			when {
				format.isSameVariant(current) -> stay
				trackBitrate < (current?.bitrate ?: 0) -> minOf(stay, BANDWIDTH_SHARE_TO_STAY)
				else -> up
			}
		if (trackBitrate > effectiveBitrate * share) return false
		candidate = format
		budget = effectiveBitrate
		return true
	}

	override fun evaluateQueueSize(
		playbackPositionUs: Long,
		queue: List<MediaChunk>,
	): Int {
		val last: MediaChunk = queue.lastOrNull() ?: return queue.size
		deferredTail = null
		if (!onDemand || !last.isLoadCompleted) return queue.size
		finished(last)
		val seconds: Double = (last.endTimeUs - playbackPositionUs).seconds() / speed
		val sample: BufferSample = meter.sample(seconds, last.durationSeconds())
		// Let Media3 find its own eligible target, including exclusions and queue throttling.
		current = last.trackFormat
		up = bandwidthShareToMoveUp(seconds)
		candidate = null
		val discard: Int = super.evaluateQueueSize(playbackPositionUs, queue)
		val target: Format? = candidate
		return if (discard < queue.size && target != null) {
			val usable: Double = minOf(sample.bandwidth, budget.toDouble())
			retain(queue, sample.copy(bandwidth = usable), playbackPositionUs, target)
		} else {
			queue.size
		}
	}

	private fun retain(
		queue: List<MediaChunk>,
		sample: BufferSample,
		playbackPositionUs: Long,
		target: Format,
	): Int {
		val from: Format = queue.last().trackFormat
		val time: Long = meter.nowMs()
		val keep: Double =
			bufferToKeep(
				sample,
				BufferLevel(from.height, from.bitrate),
				BufferLevel(target.height, target.bitrate),
				metered = metered(),
				replaced = replacements.blocked(target.height, time),
			) ?: return queue.size
		val boundary: Int = queue.indexOfFirst { (it.startTimeUs - playbackPositionUs).seconds() / speed >= keep }
		val safe: Boolean = boundary >= 0 && queue.subList(boundary, queue.size).all { it.canReplaceWith(target) }
		if (!safe) return queue.size
		return if (stillClimbing(sample, target, keep)) {
			deferredTail = queue.last()
			queue.size
		} else {
			replacements.request(target.height, time)
			boundary
		}
	}

	// Wait for the average to confirm a higher target or an earlier safe replacement boundary.
	private fun stillClimbing(
		sample: BufferSample,
		target: Format,
		keep: Double,
	): Boolean {
		val latest = (sample.latest ?: return false) / speed
		if (latest <= sample.bandwidth) return false
		val affordable = latest * bandwidthShareToMoveUp(sample.seconds)
		val shorter =
			bufferToKeep(
				sample.copy(bandwidth = latest),
				BufferLevel(current?.height ?: 0, current?.bitrate ?: 0),
				BufferLevel(target.height, target.bitrate),
			)
		val higher =
			(0 until length()).any { index ->
				val format = getFormat(index)
				format.height > target.height && format.bitrate <= affordable
			}
		return higher || (shorter != null && shorter < keep)
	}

	private fun MediaChunk.canReplaceWith(target: Format): Boolean {
		val sameCodec: Boolean = trackFormat.videoType() != null && trackFormat.videoType() == target.videoType()
		val pieceRange: Int? = trackFormat.colorInfo?.colorTransfer
		val targetRange: Int? = target.colorInfo?.colorTransfer
		val sameRange: Boolean = pieceRange == null || targetRange == null || pieceRange == targetRange
		val lower: Boolean = trackFormat.height < target.height && trackFormat.bitrate < target.bitrate
		val automatic: Boolean = trackSelectionReason != C.SELECTION_REASON_MANUAL && isLoadCompleted
		val sameFamily: Boolean = sameCodec && sameRange
		return sameFamily && lower && automatic
	}

	private fun MediaChunk.durationSeconds(): Double = (endTimeUs - startTimeUs).seconds()

	override fun shouldCancelChunkLoad(
		playbackPositionUs: Long,
		loadingChunk: Chunk,
		queue: List<MediaChunk>,
	): Boolean {
		val aheadUs: Long = loadingChunk.startTimeUs - playbackPositionUs
		val canStepDown: Boolean = aheadUs < KEEPS_VARIANT_US && hasSmallerThan(loadingChunk.trackFormat)
		if (!canStepDown) return false
		val rate: Long = meter.slowRateFor(pieceOf(loadingChunk, aheadUs)) ?: return false
		val neededNow = aheadUs <= 0L && queue.lastOrNull() === loadingChunk
		val canceled = start().cancel(loadingChunk.startTimeUs, loadingChunk.trackFormat.bitrate, neededNow)
		if (canceled) meter.replaceAt(rate)
		return canceled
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
