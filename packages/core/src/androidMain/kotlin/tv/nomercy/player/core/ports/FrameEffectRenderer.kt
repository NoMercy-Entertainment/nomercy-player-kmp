// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import android.content.Context
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.Effect
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import androidx.media3.decoder.DecoderInputBuffer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.RendererCapabilities
import androidx.media3.exoplayer.mediacodec.MediaCodecAdapter
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.video.MediaCodecVideoRenderer
import androidx.media3.exoplayer.video.PlaybackVideoGraphWrapper
import androidx.media3.exoplayer.video.VideoFrameMetadataListener
import androidx.media3.exoplayer.video.VideoFrameReleaseControl

private const val LOG_TAG = "nm-video-backend"

/**
 * Optional hook for effects that can begin CPU work before the codec releases
 * a frame to the GL surface. Never block playback or assume a frame will be
 * presented. The effect must still verify the exact timestamp on the GL thread.
 */
public fun interface VideoFramePreparation {
	public fun prepareFrame(presentationTimeUs: Long)
}

/** Optional sample hints for a frame effect. Input can be reordered or dropped. */
public interface VideoSampleTimes {
	public fun playbackStarted(value: Boolean)

	public fun inputSample(timeUs: Long)

	public fun prerollFrame(
		timeUs: Long,
		rate: Float,
	)

	public fun resetSamples()
}

/** Gives its decoder back while no picture is visible; Media3 alone only empties it. */
@androidx.annotation.OptIn(UnstableApi::class)
internal open class HideableVideoRenderer(
	builder: Builder,
	private val isPictureShown: () -> Boolean,
) : MediaCodecVideoRenderer(builder) {
	override fun onDisabled() {
		super.onDisabled()
		if (!isPictureShown()) releaseCodec()
	}
}

// This renderer is offered before the regular decoder. Let track selection
// choose the original renderer for protected, HDR and oversized streams.
@androidx.annotation.OptIn(UnstableApi::class)
internal class FrameEffectRenderer(
	builder: MediaCodecVideoRenderer.Builder,
	effect: Effect,
	isPictureShown: () -> Boolean,
	private val active: (Boolean) -> Unit,
) : HideableVideoRenderer(builder, isPictureShown) {
	private val preparation = effect as? VideoFramePreparation

	private var preroll = SeekPreroll()

	private val sampleTimes = effect as? VideoSampleTimes
	private var waitingForGraph = false
	private var firstOutput = true
	private var streamUs = -1L
	private var loopTimeUs = 0L
	private val dropTiming = FilmDropTiming()
	private val output =
		if (sampleTimes == null) {
			null
		} else {
			PendingVideoOutput { completedHold ->
				val resumed = state == Renderer.STATE_ENABLED && waitingForGraph
				val wake = resumed && completedHold
				if (state == Renderer.STATE_STARTED || wake) {
					getWakeupListener()?.onWakeup()
				}
			}
		}

	override fun createPlaybackVideoGraphWrapper(
		context: Context,
		videoFrameReleaseControl: VideoFrameReleaseControl,
	): PlaybackVideoGraphWrapper =
		// Match the Media3 builder for our decoder (no input drop threshold).
		// REDRAW needs the input frame retained by the graph. Media3 otherwise
		// throws asynchronously on the playback thread during a track change.
		PlaybackVideoGraphWrapper
			.Builder(context, videoFrameReleaseControl)
			.setEnablePlaylistMode(true)
			.apply { output?.let { setVideoGraphFactory(it) } }
			.setEnableReplayableCache(true)
			.experimentalSetLateThresholdToDropInputUs(C.TIME_UNSET)
			.setClock(clock)
			.build()
			.also { graph ->
				graph.addListener(
					object : PlaybackVideoGraphWrapper.Listener {
						override fun onFrameAvailableForRendering() = preroll.frameAvailable()
					},
				)
			}

	override fun handleMessage(
		messageType: Int,
		message: Any?,
	) {
		val metadata = messageType == Renderer.MSG_SET_VIDEO_FRAME_METADATA_LISTENER && message is VideoFrameMetadataListener
		if (output != null && metadata) {
			val listener =
				VideoFrameMetadataListener { us, ns, format, media ->
					val advancedUs = clock.elapsedRealtime() * FilmCadence.US_PER_MS - loopTimeUs
					val positionUs =
						if (streamUs >= 0L &&
							advancedUs in 0L..FilmCadence.MAX_SAMPLE_AGE_US
						) {
							streamUs + advancedUs
						} else {
							-1L
						}
					val target =
						if (state == Renderer.STATE_STARTED && playbackSpeed == 1f) {
							output.restart.announce(us, ns, System.nanoTime(), positionUs)
						} else {
							output.restart.reset()
							ns
						}
					message.onVideoFrameAboutToBeRendered(us, target, format, media)
				}
			super.handleMessage(messageType, listener)
		} else {
			super.handleMessage(messageType, message)
		}
	}

	override fun getDurationToProgressUs(
		positionUs: Long,
		elapsedRealtimeUs: Long,
		isOnBufferAvailableListenerRegistered: Boolean,
	): Long {
		val normal = super.getDurationToProgressUs(positionUs, elapsedRealtimeUs, isOnBufferAvailableListenerRegistered)
		if (output == null || state != Renderer.STATE_STARTED) return normal
		val offset = getOutputStreamOffsetUs()
		if (offset == C.TIME_UNSET || positionUs < offset) return normal
		return output.nextCheckUs(positionUs - offset, playbackSpeed, normal)
	}

	override fun render(
		positionUs: Long,
		elapsedRealtimeUs: Long,
	) {
		if (output != null) {
			val offset = getOutputStreamOffsetUs()
			streamUs = if (offset == C.TIME_UNSET || positionUs < offset) -1L else positionUs - offset
			loopTimeUs = elapsedRealtimeUs
			output.render(streamUs, state == Renderer.STATE_STARTED, playbackSpeed)
			dropTiming.reset()
		}
		super.render(positionUs, elapsedRealtimeUs)
	}

	override fun shouldDropOutputBuffer(
		earlyUs: Long,
		elapsedRealtimeUs: Long,
		isLastBuffer: Boolean,
	): Boolean {
		val lead = dropTiming.consume(earlyUs)
		return super.shouldDropOutputBuffer(earlyUs, elapsedRealtimeUs, isLastBuffer) &&
			(lead == earlyUs || super.shouldDropOutputBuffer(lead, elapsedRealtimeUs, isLastBuffer))
	}

	override fun shouldForceRenderOutputBuffer(
		earlyUs: Long,
		elapsedSinceLastRenderUs: Long,
	): Boolean {
		val force = super.shouldForceRenderOutputBuffer(earlyUs, elapsedSinceLastRenderUs)
		dropTiming.sampled(
			earlyUs,
			!force && state == Renderer.STATE_STARTED && playbackSpeed == 1f && output?.awaitingDecision == true,
		)
		return force
	}

	override fun onStarted() {
		output?.restart?.start(System.nanoTime())
		sampleTimes?.playbackStarted(true)
		super.onStarted()
	}

	override fun onStopped() {
		if (waitingForGraph || playbackSpeed != 1f) {
			output?.restart?.reset()
		} else {
			output?.restart?.stop(System.nanoTime())
		}
		super.onStopped()
		sampleTimes?.playbackStarted(false)
		if (isEnded) sampleTimes?.resetSamples()
	}

	override fun onQueueInputBuffer(buffer: DecoderInputBuffer) {
		super.onQueueInputBuffer(buffer)
		val offset = getStreamOffsetUs()
		if (offset != C.TIME_UNSET && buffer.timeUs >= offset) sampleTimes?.inputSample(buffer.timeUs - offset)
	}

	private fun resetSamples() {
		firstOutput = true
		waitingForGraph = false
		streamUs = -1L
		output?.resetWatch()
		sampleTimes?.resetSamples()
	}

	override fun onPositionReset(
		positionUs: Long,
		joining: Boolean,
		sampleStreamIsResetToKeyFrame: Boolean,
	) {
		super.onPositionReset(positionUs, joining, sampleStreamIsResetToKeyFrame)
		resetSamples()
		preroll.reset(joining)
	}

	private fun updateGraphHold() {
		val alreadyWaiting = waitingForGraph
		waitingForGraph = !isEnded &&
			output?.waiting(streamUs, state == Renderer.STATE_STARTED, playbackSpeed, clock.elapsedRealtime()) == true
		if (waitingForGraph && !alreadyWaiting) Log.i(LOG_TAG, "holding at ${streamUs}us for a late effect picture")
	}

	override fun isReady(): Boolean {
		val ready = super.isReady()
		updateGraphHold()
		if (waitingForGraph) return false
		if (state != Renderer.STATE_ENABLED || isEnded) return ready
		return preroll.ready(ready, clock.elapsedRealtime()) ||
			(ready && preroll.hasFirstFrame && output?.canStartSeek(streamUs, playbackSpeed) == true)
	}

	init {
		setVideoEffects(listOf(effect))
	}

	override fun getDecoderInfos(
		mediaCodecSelector: MediaCodecSelector,
		format: Format,
		requiresSecureDecoder: Boolean,
	): List<MediaCodecInfo> {
		val codecs = super.getDecoderInfos(mediaCodecSelector, format, requiresSecureDecoder)
		return frameEffectDecoders(codecs, format, requiresSecureDecoder) { it.isFormatSupported(format) }
	}

	override fun supportsFormat(
		mediaCodecSelector: MediaCodecSelector,
		format: Format,
	): Int {
		if (!canProcessFrame(format)) return RendererCapabilities.create(C.FORMAT_UNSUPPORTED_TYPE)
		val capabilities = super.supportsFormat(mediaCodecSelector, format)
		return capabilities and RendererCapabilities.TUNNELING_SUPPORTED.inv()
	}

	// The effect and the frame metadata listener must see the same media PTS
	// even when a stream was first prepared at a nonzero resume position.
	override fun getBufferTimestampAdjustmentUs(): Long = -getOutputStreamOffsetUs()

	override fun renderOutputBufferV21(
		codec: MediaCodecAdapter,
		index: Int,
		presentationTimeUs: Long,
		releaseTimeNs: Long,
	) {
		// Media3 has already removed the stream offset here and filtered
		// decode-only buffers, including those before a seek target.
		preparation?.prepareFrame(presentationTimeUs)
		val prerollOutput = firstOutput || state == Renderer.STATE_ENABLED
		if (sampleTimes != null && prerollOutput) {
			firstOutput = false
			val formats = streamFormats
			val rate = formats.firstOrNull()?.frameRate ?: -1f
			sampleTimes.prerollFrame(presentationTimeUs, if (formats.all { it.frameRate == rate }) rate else -1f)
		}
		super.renderOutputBufferV21(codec, index, presentationTimeUs, releaseTimeNs)
		output?.submit(presentationTimeUs)
	}

	override fun onEnabled(
		joining: Boolean,
		mayRenderStartOfStream: Boolean,
	) {
		preroll = SeekPreroll()
		super.onEnabled(joining, mayRenderStartOfStream)
		active(true)
	}

	override fun onDisabled() {
		resetSamples()
		try {
			super.onDisabled()
		} finally {
			active(false)
		}
	}
}
