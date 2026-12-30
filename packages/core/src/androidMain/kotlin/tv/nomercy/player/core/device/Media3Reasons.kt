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
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.mediacodec.MediaCodecRenderer
import tv.nomercy.player.core.ports.SourceOutage
import java.io.EOFException
import java.io.FileNotFoundException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.net.UnknownServiceException
import java.security.cert.CertificateException
import javax.net.ssl.SSLException
import javax.net.ssl.SSLPeerUnverifiedException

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
		PlaybackException.ERROR_CODE_AUDIO_TRACK_OFFLOAD_INIT_FAILED to ReasonCode.MEASURED_NO_SOUND,
		PlaybackException.ERROR_CODE_AUDIO_TRACK_OFFLOAD_WRITE_FAILED to ReasonCode.MEASURED_NO_SOUND,
		PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE to ReasonCode.SERVER_ERROR,
		PlaybackException.ERROR_CODE_IO_NO_PERMISSION to ReasonCode.ACCESS_DENIED,
		PlaybackException.ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED to ReasonCode.NETWORK_UNREACHABLE,
		PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE to ReasonCode.SOURCE_CORRUPT,
		PlaybackException.ERROR_CODE_TIMEOUT to ReasonCode.ENGINE_FAILED,
		PlaybackException.ERROR_CODE_FAILED_RUNTIME_CHECK to ReasonCode.ENGINE_FAILED,
		PlaybackException.ERROR_CODE_VIDEO_FRAME_PROCESSOR_INIT_FAILED to ReasonCode.ENGINE_FAILED,
		PlaybackException.ERROR_CODE_VIDEO_FRAME_PROCESSING_FAILED to ReasonCode.ENGINE_FAILED,
	)

/** A decoder says these before it plays anything, so a damaged piece cannot be the cause. */
private val REFUSED_AT_START_CODES: Set<Int> =
	setOf(
		PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
		PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
		PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
	)

internal fun isRefusedAtStart(error: PlaybackException): Boolean = error.errorCode in REFUSED_AT_START_CODES

/** A licence that did not come says nothing about the file until the reason it did not come is known. */
private val LICENCE_CODES: Set<Int> =
	setOf(
		PlaybackException.ERROR_CODE_DRM_PROVISIONING_FAILED,
		PlaybackException.ERROR_CODE_DRM_LICENSE_ACQUISITION_FAILED,
	)

/** Media3 keeps all its codes about protected files in this range. */
private val PROTECTION_CODES: IntRange = 6000..6999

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
			isRedirectLoop(error) -> ReasonCode.SERVER_ERROR
			error.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS ->
				reasonOfStatus(SourceOutage.httpStatusOf(error))
			error.errorCode in LICENCE_CODES -> reasonOfLicence(error)
			error.errorCode in PROTECTION_CODES -> ReasonCode.SOURCE_PROTECTED
			isWithoutFreeDecoder(error) -> ReasonCode.DECODERS_IN_USE
			hasNoDecoder(error) -> ReasonCode.VIDEO_CODEC_MISSING
			error.errorCode == PlaybackException.ERROR_CODE_IO_UNSPECIFIED ->
				reasonOfThrown(error) ?: ReasonCode.UNEXPLAINED_ERROR
			else -> REASONS[error.errorCode] ?: ReasonCode.UNEXPLAINED_ERROR
		}
	return if (isAboutSound(error)) SOUND_REASONS[reason] ?: reason else reason
}

/** A server that sends the player round in a circle answers, so the line is not the fault. */
private fun isRedirectLoop(error: PlaybackException): Boolean =
	causesOf(error)
		.mapNotNull { it.message }
		.any { message -> REDIRECT_LOOP_WORDS.any(message::startsWith) }

/** A redirect loop, a refused certificate or plain http, or a file cut short: asking again gives the same. */
internal fun isPermanentSourceFault(error: PlaybackException): Boolean {
	// The data source of Android wears the code of a failed connection for a refused certificate and plain http.
	val isRefusedByPolicy: Boolean =
		causesOf(error).any { cause ->
			cause is CertificateException ||
				cause is SSLPeerUnverifiedException ||
				(cause is UnknownServiceException && cause.message.orEmpty().startsWith(CLEARTEXT_WORD))
		}
	return isRedirectLoop(error) ||
		error.errorCode == PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED ||
		isRefusedByPolicy ||
		(error.errorCode == PlaybackException.ERROR_CODE_IO_UNSPECIFIED && isCutShort(error))
}

/** The server's name has no address. */
internal fun isNameUnknown(error: PlaybackException): Boolean = causesOf(error).any { it is UnknownHostException }

private const val CLEARTEXT_WORD = "CLEARTEXT"

// A line that closed early comes wrapped by the data source; the bare one comes from reading the file.
private fun isCutShort(error: PlaybackException): Boolean =
	causesOf(error).any { it is EOFException } && causesOf(error).none { it is HttpDataSource.HttpDataSourceException }

/** What the data source of Android and the one of Media3 say when they give up on redirects. */
private val REDIRECT_LOOP_WORDS: List<String> = listOf("Too many follow-up requests", "Too many redirects")

/** What the thrown causes say when the code of Media3 does not. Null when they say nothing either. */
private fun reasonOfThrown(error: PlaybackException): ReasonCode? =
	causesOf(error).firstNotNullOfOrNull { cause ->
		when (cause) {
			is UnknownHostException, is ConnectException, is SocketTimeoutException, is SSLException ->
				ReasonCode.NETWORK_UNREACHABLE
			is FileNotFoundException -> ReasonCode.SOURCE_MISSING
			is EOFException -> ReasonCode.SOURCE_CORRUPT
			else -> null
		}
	}

@OptIn(UnstableApi::class)
private fun reasonOfLicence(error: PlaybackException): ReasonCode {
	val answered: HttpDataSource.InvalidResponseCodeException? =
		causesOf(error).filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()
	if (answered != null) return reasonOfStatus(answered.responseCode)
	return reasonOfThrown(error) ?: ReasonCode.SOURCE_PROTECTED
}

/** The device has no decoder at all for the format, which is not a decoder that failed. */
@OptIn(UnstableApi::class)
private fun hasNoDecoder(error: PlaybackException): Boolean =
	causesOf(error)
		.filterIsInstance<MediaCodecRenderer.DecoderInitializationException>()
		.any { it.codecInfo == null }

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
