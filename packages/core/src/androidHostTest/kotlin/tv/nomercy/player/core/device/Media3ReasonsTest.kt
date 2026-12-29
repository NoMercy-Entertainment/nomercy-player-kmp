// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import android.media.MediaCodec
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
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter
import java.io.IOException
import java.net.NoRouteToHostException
import java.net.ProtocolException
import kotlin.test.Test
import kotlin.test.assertEquals

/** The Media3 rows of chapter 9 of the contract. */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Media3ReasonsTest {
	private fun reasonFor(
		code: Int,
		cause: Throwable? = null,
	): ReasonCode = reasonOf(PlaybackException("test", cause, code))

	private fun reasonForStatus(status: Int): ReasonCode {
		val request = DataSpec(Uri.parse("https://example.com/film.mp4"))
		val refused = HttpDataSource.InvalidResponseCodeException(status, null, null, emptyMap(), request, ByteArray(0))
		return reasonFor(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS, refused)
	}

	private fun codecException(code: Int): MediaCodec.CodecException =
		ReflectionHelpers.callConstructor(
			MediaCodec.CodecException::class.java,
			ClassParameter.from(Int::class.javaPrimitiveType, code),
			ClassParameter.from(Int::class.javaPrimitiveType, 0),
			ClassParameter.from(String::class.java, "test"),
		)

	@Test
	fun everyMedia3RowOfTheContractHasItsReason() {
		val rows: Map<Int, ReasonCode> =
			mapOf(
				PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED to ReasonCode.NETWORK_UNREACHABLE,
				PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT to ReasonCode.NETWORK_UNREACHABLE,
				PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND to ReasonCode.SOURCE_MISSING,
				PlaybackException.ERROR_CODE_IO_UNSPECIFIED to ReasonCode.UNEXPLAINED_ERROR,
				PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED to ReasonCode.SOURCE_CORRUPT,
				PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED to ReasonCode.SOURCE_CORRUPT,
				PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED to ReasonCode.CONTAINER_UNSUPPORTED,
				PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED to ReasonCode.CONTAINER_UNSUPPORTED,
				PlaybackException.ERROR_CODE_DECODER_INIT_FAILED to ReasonCode.MEASURED_DECODE_ERROR,
				PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED to ReasonCode.MEASURED_DECODE_ERROR,
				PlaybackException.ERROR_CODE_DECODING_FAILED to ReasonCode.MEASURED_DECODE_ERROR,
				PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES to ReasonCode.VIDEO_COMBINATION_UNSUPPORTED,
				PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED to ReasonCode.VIDEO_CODEC_MISSING,
				PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED to ReasonCode.MEASURED_NO_SOUND,
				PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED to ReasonCode.MEASURED_NO_SOUND,
				PlaybackException.ERROR_CODE_DRM_LICENSE_EXPIRED to ReasonCode.SOURCE_PROTECTED,
			)
		assertEquals(rows, rows.mapValues { (code, _) -> reasonFor(code) })
	}

	@Test
	fun aRefusedRequestIsNamedByItsStatus() {
		val expected: Map<Int, ReasonCode> =
			mapOf(
				401 to ReasonCode.ACCESS_DENIED,
				403 to ReasonCode.ACCESS_DENIED,
				404 to ReasonCode.SOURCE_MISSING,
				410 to ReasonCode.SOURCE_MISSING,
				503 to ReasonCode.SERVER_ERROR,
			)
		assertEquals(expected, expected.mapValues { (status, _) -> reasonForStatus(status) })
	}

	@Test
	fun aDecoderThatIsTakenIsNotTheFaultOfTheSource() {
		val taken: Throwable = codecException(MediaCodec.CodecException.ERROR_INSUFFICIENT_RESOURCE)
		assertEquals(
			ReasonCode.DECODERS_IN_USE,
			reasonFor(PlaybackException.ERROR_CODE_DECODER_INIT_FAILED, IllegalStateException(taken)),
		)
		assertEquals(
			ReasonCode.MEASURED_DECODE_ERROR,
			reasonFor(PlaybackException.ERROR_CODE_DECODER_INIT_FAILED, codecException(-1)),
		)
		assertEquals(
			ReasonCode.DECODERS_IN_USE,
			reasonFor(PlaybackException.ERROR_CODE_DECODING_RESOURCES_RECLAIMED),
		)
	}

	@Test
	fun aScreenThatRefusesProtectedVideoIsNamedAndAKeyIsNot() {
		val refused = MediaCodec.CryptoException(MediaCodec.CryptoException.ERROR_INSUFFICIENT_OUTPUT_PROTECTION, "test")
		val withoutKey = MediaCodec.CryptoException(MediaCodec.CryptoException.ERROR_NO_KEY, "test")

		assertEquals(
			ReasonCode.SCREEN_HDCP_MISSING,
			reasonFor(PlaybackException.ERROR_CODE_DRM_DISALLOWED_OPERATION, refused),
		)
		assertEquals(
			ReasonCode.SCREEN_HDCP_MISSING,
			reasonFor(PlaybackException.ERROR_CODE_UNSPECIFIED, IllegalStateException(refused)),
			"a codec that works on its own thread",
		)
		assertEquals(
			ReasonCode.SOURCE_PROTECTED,
			reasonFor(PlaybackException.ERROR_CODE_DRM_DISALLOWED_OPERATION, withoutKey),
		)
	}

	@Test
	fun aRedirectLoopIsAFaultOfTheServerAndNotOfTheLine() {
		val platform = ProtocolException("Too many follow-up requests: 21")
		val engine = NoRouteToHostException("Too many redirects: 21")

		assertEquals(
			ReasonCode.SERVER_ERROR,
			reasonFor(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, IOException(platform)),
		)
		assertEquals(
			ReasonCode.SERVER_ERROR,
			reasonFor(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, engine),
		)
		assertEquals(
			ReasonCode.NETWORK_UNREACHABLE,
			reasonFor(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, NoRouteToHostException("down")),
		)
	}

	private fun reasonForSound(code: Int): ReasonCode {
		val sound: Format = Format.Builder().setSampleMimeType(MimeTypes.AUDIO_DTS).build()
		val cause = IllegalStateException("test")
		return reasonOf(
			ExoPlaybackException.createForRenderer(cause, "audio", 1, sound, C.FORMAT_HANDLED, false, code),
		)
	}

	@Test
	fun aSoundDecoderThatRefusesIsNotNamedAsVideo() {
		assertEquals(
			ReasonCode.SOUND_CODEC_MISSING,
			reasonForSound(PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED),
		)
		assertEquals(
			ReasonCode.SOUND_COMBINATION_UNSUPPORTED,
			reasonForSound(PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES),
		)
	}
}
