// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.mediacodec.MediaCodecRenderer
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.EOFException
import java.io.FileNotFoundException
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException
import kotlin.test.Test
import kotlin.test.assertEquals

/** Codes that say little, and causes that say more than their code. */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Media3CausesTest {
	private fun reasonFor(
		code: Int,
		cause: Throwable? = null,
	): ReasonCode = reasonOf(PlaybackException("test", cause, code))

	private val request: DataSpec = DataSpec(Uri.parse("https://example.com/film.mp4"))

	@Test
	fun aFaultInsideTheEngineIsSaidAsOne() {
		val codes: List<Int> =
			listOf(
				PlaybackException.ERROR_CODE_TIMEOUT,
				PlaybackException.ERROR_CODE_FAILED_RUNTIME_CHECK,
				PlaybackException.ERROR_CODE_VIDEO_FRAME_PROCESSOR_INIT_FAILED,
				PlaybackException.ERROR_CODE_VIDEO_FRAME_PROCESSING_FAILED,
			)

		assertEquals(codes.map { ReasonCode.ENGINE_FAILED }, codes.map { reasonFor(it) })
	}

	@Test
	fun aCodeThatKnowsItsCauseIsNotUnexplained() {
		val rows: Map<Int, ReasonCode> =
			mapOf(
				PlaybackException.ERROR_CODE_AUDIO_TRACK_OFFLOAD_WRITE_FAILED to ReasonCode.MEASURED_NO_SOUND,
				PlaybackException.ERROR_CODE_AUDIO_TRACK_OFFLOAD_INIT_FAILED to ReasonCode.MEASURED_NO_SOUND,
				PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE to ReasonCode.SERVER_ERROR,
				PlaybackException.ERROR_CODE_IO_NO_PERMISSION to ReasonCode.ACCESS_DENIED,
				PlaybackException.ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED to ReasonCode.NETWORK_UNREACHABLE,
				PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE to ReasonCode.SOURCE_CORRUPT,
			)

		assertEquals(rows, rows.mapValues { (code, _) -> reasonFor(code) })
	}

	@Test
	fun anUnnamedReadFaultIsNamedByWhatWasThrown() {
		val rows: Map<IOException, ReasonCode> =
			mapOf(
				UnknownHostException("example.com") to ReasonCode.NETWORK_UNREACHABLE,
				ConnectException("refused") to ReasonCode.NETWORK_UNREACHABLE,
				SocketTimeoutException("timeout") to ReasonCode.NETWORK_UNREACHABLE,
				SSLHandshakeException("handshake") to ReasonCode.NETWORK_UNREACHABLE,
				FileNotFoundException("film.mp4") to ReasonCode.SOURCE_MISSING,
				EOFException("cut short") to ReasonCode.SOURCE_CORRUPT,
			)

		assertEquals(
			rows.values.toList(),
			rows.keys.map { reasonFor(PlaybackException.ERROR_CODE_IO_UNSPECIFIED, IllegalStateException(it)) },
		)
	}

	@Test
	fun aDeviceWithoutADecoderForTheFormatIsMissingTheCodec() {
		assertEquals(ReasonCode.VIDEO_CODEC_MISSING, reasonOf(withoutDecoder(MimeTypes.VIDEO_DOLBY_VISION)))
		assertEquals(ReasonCode.SOUND_CODEC_MISSING, reasonOf(withoutDecoder(MimeTypes.AUDIO_DTS)))
	}

	@Test
	fun aLicenceThatNeverArrivedIsNotAProtectedSource() {
		val unreachable =
			HttpDataSource.HttpDataSourceException(
				UnknownHostException("example.com"),
				request,
				PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
				HttpDataSource.HttpDataSourceException.TYPE_OPEN,
			)
		val refused = HttpDataSource.InvalidResponseCodeException(403, null, null, emptyMap(), request, ByteArray(0))
		val code: Int = PlaybackException.ERROR_CODE_DRM_LICENSE_ACQUISITION_FAILED

		assertEquals(ReasonCode.NETWORK_UNREACHABLE, reasonFor(code, unreachable))
		assertEquals(ReasonCode.ACCESS_DENIED, reasonFor(code, refused))
		assertEquals(ReasonCode.SOURCE_PROTECTED, reasonFor(code))
	}

	private fun withoutDecoder(mimeType: String): PlaybackException {
		val format: Format = Format.Builder().setSampleMimeType(mimeType).build()
		val cause = MediaCodecRenderer.DecoderInitializationException(format, null, false, -49_998)
		return ExoPlaybackException.createForRenderer(
			cause,
			"renderer",
			0,
			format,
			C.FORMAT_HANDLED,
			false,
			PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
		)
	}
}
