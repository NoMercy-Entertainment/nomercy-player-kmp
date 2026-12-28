// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import android.media.MediaCodec
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlaybackException
import tv.nomercy.player.core.ports.SourceOutage

private val REASONS: Map<Int, ReasonCode> =
	mapOf(
		PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED to ReasonCode.NETWORK_UNREACHABLE,
		PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT to ReasonCode.NETWORK_UNREACHABLE,
		PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND to ReasonCode.SOURCE_MISSING,
		PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED to ReasonCode.SOURCE_CORRUPT,
		PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED to ReasonCode.SOURCE_CORRUPT,
		PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED to ReasonCode.CONTAINER_UNSUPPORTED,
		PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED to ReasonCode.CONTAINER_UNSUPPORTED,
		PlaybackException.ERROR_CODE_DECODER_INIT_FAILED to ReasonCode.MEASURED_DECODE_ERROR,
		PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED to ReasonCode.MEASURED_DECODE_ERROR,
		PlaybackException.ERROR_CODE_DECODING_FAILED to ReasonCode.MEASURED_DECODE_ERROR,
		PlaybackException.ERROR_CODE_DECODING_RESOURCES_RECLAIMED to ReasonCode.DECODERS_IN_USE,
		PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES to ReasonCode.VIDEO_COMBINATION_UNSUPPORTED,
		PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED to ReasonCode.VIDEO_CODEC_MISSING,
		PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED to ReasonCode.MEASURED_NO_SOUND,
		PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED to ReasonCode.MEASURED_NO_SOUND,
	)

/** Media3 keeps all its codes about protected files in this range. */
private val PROTECTION_CODES: IntRange = 6000..6999

private val NO_ACCESS: Set<Int> = setOf(401, 403)
private val GONE: Set<Int> = setOf(404, 410)
private val SERVER_FAULTS: IntRange = 500..599

private val NO_FREE_DECODER: Set<Int> =
	setOf(MediaCodec.CodecException.ERROR_INSUFFICIENT_RESOURCE, MediaCodec.CodecException.ERROR_RECLAIMED)

/** Media3 has one code for a picture and a sound that the decoder refuses. */
private val SOUND_REASONS: Map<ReasonCode, ReasonCode> =
	mapOf(
		ReasonCode.VIDEO_COMBINATION_UNSUPPORTED to ReasonCode.SOUND_COMBINATION_UNSUPPORTED,
		ReasonCode.VIDEO_CODEC_MISSING to ReasonCode.SOUND_CODEC_MISSING,
	)

/** What an error of ExoPlayer means. A verdict about the source that already says no goes before it. */
internal fun reasonOf(error: PlaybackException): ReasonCode {
	val reason: ReasonCode =
		when {
			// Asked first: a codec that works on its own thread gives this error without a code of Media3.
			isRefusedByScreen(error) -> ReasonCode.SCREEN_HDCP_MISSING
			error.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS ->
				statusReason(SourceOutage.httpStatusOf(error))
			error.errorCode in PROTECTION_CODES -> ReasonCode.SOURCE_PROTECTED
			isWithoutFreeDecoder(error) -> ReasonCode.DECODERS_IN_USE
			else -> REASONS[error.errorCode] ?: ReasonCode.UNEXPLAINED_ERROR
		}
	return if (isAboutSound(error)) SOUND_REASONS[reason] ?: reason else reason
}

/** What ExoPlayer says about a picture it does not play, as one of its `C.FORMAT_` answers. */
internal fun reasonOfSupport(support: Int?): ReasonCode =
	when (support) {
		C.FORMAT_UNSUPPORTED_TYPE, C.FORMAT_UNSUPPORTED_SUBTYPE -> ReasonCode.VIDEO_CODEC_MISSING
		C.FORMAT_EXCEEDS_CAPABILITIES -> ReasonCode.VIDEO_COMBINATION_UNSUPPORTED
		C.FORMAT_UNSUPPORTED_DRM -> ReasonCode.SOURCE_PROTECTED
		else -> ReasonCode.UNEXPLAINED_ERROR
	}

@OptIn(UnstableApi::class)
internal fun isAboutSound(error: PlaybackException): Boolean =
	MimeTypes.isAudio((error as? ExoPlaybackException)?.rendererFormat?.sampleMimeType)

private fun statusReason(status: Int): ReasonCode =
	when (status) {
		in NO_ACCESS -> ReasonCode.ACCESS_DENIED
		in GONE -> ReasonCode.SOURCE_MISSING
		in SERVER_FAULTS -> ReasonCode.SERVER_ERROR
		else -> ReasonCode.UNEXPLAINED_ERROR
	}

private fun causesOf(error: PlaybackException): Sequence<Throwable> = generateSequence<Throwable>(error) { it.cause }

private fun isWithoutFreeDecoder(error: PlaybackException): Boolean =
	causesOf(error)
		.filterIsInstance<MediaCodec.CodecException>()
		.any { it.errorCode in NO_FREE_DECODER }

/** The cable or the screen has no protection, or less than the file asks for. */
private fun isRefusedByScreen(error: PlaybackException): Boolean =
	causesOf(error)
		.filterIsInstance<MediaCodec.CryptoException>()
		.any { it.errorCode == MediaCodec.CryptoException.ERROR_INSUFFICIENT_OUTPUT_PROTECTION }
