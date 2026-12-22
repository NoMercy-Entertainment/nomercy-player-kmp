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
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.video.PlaybackVideoGraphWrapper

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
	val hasFirstFrame: Boolean get() = remaining == 1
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
