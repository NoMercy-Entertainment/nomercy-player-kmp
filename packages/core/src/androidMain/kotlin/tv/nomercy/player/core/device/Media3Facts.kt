// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import android.media.MediaCodec
import android.media.MediaCodecList
import android.os.Build
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.mediacodec.MediaCodecDecoderException
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.mediacodec.MediaCodecRenderer
import tv.nomercy.player.core.errors.ErrorFacts
import tv.nomercy.player.core.errors.FailedDevice
import tv.nomercy.player.core.errors.FailedSource
import tv.nomercy.player.core.errors.PlatformAnswer
import tv.nomercy.player.core.errors.partOf
import tv.nomercy.player.core.errors.redacted
import tv.nomercy.player.core.ports.SourceOutage

private class NamedDecoder(
	val name: String,
	val isHardware: Boolean?,
)

/** The facts of an error ExoPlayer threw. */
@OptIn(UnstableApi::class)
internal fun factsOf(
	error: PlaybackException,
	reason: ReasonCode,
	moment: FailureMoment,
	host: DeviceHost,
): ErrorFacts {
	val format: Format? = (error as? ExoPlaybackException)?.rendererFormat ?: moment.format
	val decoder: NamedDecoder? = thrownDecoderOf(error) ?: moment.decoder?.let { NamedDecoder(it, isHardware(it)) }
	return ErrorFacts(
		// A decode failure that names no renderer names no stream, so no part.
		part = partOf(reason, isAboutSound(error)).takeUnless { isStreamUnnamed(error, reason) },
		platform =
			PlatformAnswer(
				code = error.errorCodeName,
				text = redacted(thrownText(error)),
				decoder = decoder?.name,
				isHardwareDecoder = decoder?.isHardware,
				httpStatus = SourceOutage.httpStatusOf(error).takeIf { it > 0 },
			),
		source = format?.let { sourceOf(it, moment.sourceId) },
		device = failedDevice(host),
		atSeconds = moment.atSeconds,
		tried = moment.tried,
	)
}

@OptIn(UnstableApi::class)
private fun isStreamUnnamed(
	error: PlaybackException,
	reason: ReasonCode,
): Boolean =
	reason == ReasonCode.MEASURED_DECODE_ERROR &&
		(error as? ExoPlaybackException)?.type != ExoPlaybackException.TYPE_RENDERER

/** ExoPlayer can leave a track without a decoder without throwing. */
@OptIn(UnstableApi::class)
internal fun factsWithoutTrack(
	reason: ReasonCode,
	moment: FailureMoment,
	host: DeviceHost,
): ErrorFacts =
	ErrorFacts(
		part = partOf(reason) ?: Part.VIDEO_DECODER,
		platform =
			if (reason == ReasonCode.SOUND_CODEC_MISSING) {
				PlatformAnswer(code = "NO_SUPPORTED_AUDIO_TRACK", text = "no audio track is supported")
			} else {
				PlatformAnswer(code = "NO_SUPPORTED_VIDEO_TRACK", text = "no video track is supported")
			},
		source = moment.format?.let { sourceOf(it, moment.sourceId) },
		device = failedDevice(host),
		atSeconds = moment.atSeconds,
		tried = moment.tried,
	)

private fun failedDevice(host: DeviceHost): FailedDevice {
	val ranges: HostAnswer<Set<VideoRange>> = host.screen().ranges
	return FailedDevice(
		name = "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
		screenRanges = (ranges as? HostAnswer.Known)?.value?.map { it.name }.orEmpty(),
		soundOutput = host.soundOutput().type.name,
	)
}

@OptIn(UnstableApi::class)
private fun sourceOf(
	format: Format,
	id: String?,
): FailedSource =
	FailedSource(
		id = id,
		mimeType = format.sampleMimeType,
		codecs = format.codecs,
		width = format.width.takeIf { it > 0 },
		height = format.height.takeIf { it > 0 },
		frameRate = format.frameRate.takeIf { it > 0 }?.toDouble(),
		bitrate = format.bitrate.takeIf { it > 0 },
		sampleRateHz = format.sampleRate.takeIf { it > 0 },
		channels = format.channelCount.takeIf { it > 0 },
		colorTransfer =
			when (format.colorInfo?.colorTransfer) {
				C.COLOR_TRANSFER_ST2084 -> "pq"
				C.COLOR_TRANSFER_HLG -> "hlg"
				C.COLOR_TRANSFER_SDR -> "sdr"
				else -> null
			},
	)

/** Every cause with its own words; the code of a codec that only the system understands goes with it. */
private fun thrownText(error: PlaybackException): String {
	val causes: List<Throwable> = generateSequence(error.cause) { it.cause }.toList()
	if (causes.isEmpty()) return error.message.orEmpty()
	return causes.joinToString(" <- ") { cause ->
		val diagnostic: String? = (cause as? MediaCodec.CodecException)?.diagnosticInfo
		listOfNotNull("${cause.javaClass.simpleName}: ${cause.message}", diagnostic).joinToString(" ")
	}
}

@OptIn(UnstableApi::class)
private fun thrownDecoderOf(error: PlaybackException): NamedDecoder? {
	val info: MediaCodecInfo? =
		generateSequence<Throwable>(error) { it.cause }.firstNotNullOfOrNull { cause ->
			(cause as? MediaCodecRenderer.DecoderInitializationException)?.codecInfo
				?: (cause as? MediaCodecDecoderException)?.codecInfo
		}
	return info?.let { NamedDecoder(it.name, it.hardwareAccelerated) }
}

/** Null when the system cannot tell a chip from a decoder that runs on the processor. */
private fun isHardware(decoder: String): Boolean? {
	if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
	return MediaCodecList(MediaCodecList.REGULAR_CODECS)
		.codecInfos
		.firstOrNull { it.name == decoder }
		?.isHardwareAccelerated
}
