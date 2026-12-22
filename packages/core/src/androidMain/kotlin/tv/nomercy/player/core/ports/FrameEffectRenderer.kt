// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.Effect
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.RendererCapabilities
import androidx.media3.exoplayer.mediacodec.MediaCodecAdapter
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.video.MediaCodecVideoRenderer
import androidx.media3.exoplayer.video.PlaybackVideoGraphWrapper
import androidx.media3.exoplayer.video.VideoFrameReleaseControl

/**
 * Optional hook for effects that can begin CPU work before the codec releases
 * a frame to the GL surface. Never block playback or assume a frame will be
 * presented. The effect must still verify the exact timestamp on the GL thread.
 */
public fun interface VideoFramePreparation {
	public fun prepareFrame(presentationTimeUs: Long)
}

// This renderer is offered before the regular decoder. Let track selection
// choose the original renderer for protected, HDR and oversized streams.
@androidx.annotation.OptIn(UnstableApi::class)
internal class FrameEffectRenderer(
	builder: Builder,
	effect: Effect,
	private val active: (Boolean) -> Unit,
) : MediaCodecVideoRenderer(builder) {
	private val preparation = effect as? VideoFramePreparation

	private var preroll = SeekPreroll()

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

	override fun onPositionReset(
		positionUs: Long,
		joining: Boolean,
		sampleStreamIsResetToKeyFrame: Boolean,
	) {
		super.onPositionReset(positionUs, joining, sampleStreamIsResetToKeyFrame)
		preroll.reset(joining)
	}

	override fun isReady(): Boolean {
		val ready = super.isReady()
		if (state != Renderer.STATE_ENABLED || isEnded) return ready
		return preroll.ready(ready, clock.elapsedRealtime())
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
		super.renderOutputBufferV21(codec, index, presentationTimeUs, releaseTimeNs)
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
		try {
			super.onDisabled()
		} finally {
			active(false)
		}
	}
}

// The Goldfish AVC decoder can block presentation of an already processed
// frame during flush. Prefer the platform AVC decoder only if it can play
// this exact clear format. Preserve the selector's other candidates in order.
@androidx.annotation.OptIn(UnstableApi::class)
internal fun frameEffectDecoders(
	codecs: List<MediaCodecInfo>,
	format: Format,
	secure: Boolean,
	supports: (MediaCodecInfo) -> Boolean,
): List<MediaCodecInfo> {
	val clearAvc = !secure && format.sampleMimeType == MimeTypes.VIDEO_H264
	val goldfish = clearAvc && codecs.firstOrNull()?.name == "c2.goldfish.h264.decoder"
	if (!goldfish || !canProcessFrame(format)) return codecs
	val avc = codecs.indexOfFirst { it.name == "c2.android.avc.decoder" }
	if (avc < 0 || !supports(codecs[avc])) return codecs
	return codecs.toMutableList().apply { add(0, removeAt(avc)) }
}

private const val MAX_EFFECT_WIDTH = 1920
private const val MAX_EFFECT_HEIGHT = 1080

@androidx.annotation.OptIn(UnstableApi::class)
internal fun canProcessFrame(format: Format): Boolean =
	format.drmInitData == null &&
		format.cryptoType == C.CRYPTO_TYPE_NONE &&
		format.colorInfo?.colorTransfer != C.COLOR_TRANSFER_ST2084 &&
		format.colorInfo?.colorTransfer != C.COLOR_TRANSFER_HLG &&
		format.sampleMimeType != "video/dolby-vision" &&
		format.colorInfo?.hdrStaticInfo == null &&
		format.width in 1..MAX_EFFECT_WIDTH &&
		format.height in 1..MAX_EFFECT_HEIGHT

// PlaybackVideoGraphWrapper posts output notifications to the playback looper
// and discards notifications from before a flush. Count processed pictures,
// not codec submissions (which can still be queued on the GL thread).
internal class SeekPreroll {
	private var initialPosition = true
	private var remaining = 0
	private var deadlineMs: Long? = null

	fun reset(joining: Boolean) {
		remaining = if (initialPosition || joining) 0 else 2
		initialPosition = false
		deadlineMs = null
	}

	fun frameAvailable() {
		if (remaining > 0) remaining--
	}

	fun ready(
		rendererReady: Boolean,
		nowMs: Long,
	): Boolean {
		if (!rendererReady || remaining == 0) return rendererReady
		// The first picture is already on screen. Keep the playback clock
		// stopped until its successor is available, without blocking render().
		// A single-frame tail or a stalled graph must not hold audio forever.
		val deadline = deadlineMs ?: (nowMs + MAX_WAIT_MS).also { deadlineMs = it }
		if (nowMs < deadline) return false
		remaining = 0
		return true
	}

	companion object {
		const val MAX_WAIT_MS = 100L
	}
}
