// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import android.media.MediaCodec
import android.media.MediaDrm
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import tv.nomercy.player.core.controllers.ComposedPlayer
import tv.nomercy.player.core.device.Part
import tv.nomercy.player.core.device.ReasonCode
import tv.nomercy.player.core.errors.part
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.PlayerErrorEvent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** An error of ExoPlayer arrives with what a developer needs to solve it. */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ExoErrorFactsTest {
	private fun heardAfter(error: PlaybackException): PlayerErrorEvent {
		val backend = ExoPlayerVideoBackend(ApplicationProvider.getApplicationContext())
		val errors: MutableList<PlayerErrorEvent> = mutableListOf()
		ComposedPlayer(backend = backend).on(CoreEvents.Error) { errors += it }
		shadowOf(Looper.getMainLooper()).idle()

		backend.engineListener.onPlayerError(error)
		shadowOf(Looper.getMainLooper()).idle()
		backend.release()
		shadowOf(Looper.getMainLooper()).idle()
		return errors.single()
	}

	private fun assertProtectionError(failure: PlaybackException) {
		val reported = heardAfter(failure)
		assertEquals(ReasonCode.SOURCE_PROTECTED, reported.reason)
		assertTrue(failure.errorCodeName in reported.context["facts"].toString())
	}

	// protection/key-failure
	@Test
	fun aFailedKeyRequestReachesTheAppAsAPlaybackError() {
		val failure = PlaybackException("key unavailable", null, PlaybackException.ERROR_CODE_DRM_LICENSE_ACQUISITION_FAILED)
		assertProtectionError(failure)
	}

	// protection/license-rejected
	@Test
	fun aLicenseRejectedByTheDeviceReachesTheAppAsAPlaybackError() {
		val rejection = MediaCodec.CryptoException(MediaDrm.ErrorCodes.ERROR_LICENSE_PARSE, "license rejected")
		val code = PlaybackException.ERROR_CODE_DRM_CONTENT_ERROR
		assertProtectionError(PlaybackException("cannot install license", rejection, code))
	}

	// protection/expiry
	@Test
	fun aLicenseExpiredByTheEngineReachesTheAppAsAPlaybackError() {
		val failure = PlaybackException("keys expired", null, PlaybackException.ERROR_CODE_DRM_LICENSE_EXPIRED)
		assertProtectionError(failure)
	}

	@Test
	fun aFailedDecodeSaysWhatThePlatformSaidAndOnWhat() {
		val format: Format =
			Format
				.Builder()
				.setSampleMimeType(MimeTypes.VIDEO_H265)
				.setCodecs("hvc1.2.4.L150.B0")
				.setWidth(3840)
				.setHeight(2160)
				.build()
		val failure: PlaybackException =
			ExoPlaybackException.createForRenderer(
				MediaCodec.CryptoException(MediaCodec.CryptoException.ERROR_NO_KEY, "output buffer was lost"),
				"MediaCodecVideoRenderer",
				0,
				format,
				C.FORMAT_HANDLED,
				false,
				PlaybackException.ERROR_CODE_DECODING_FAILED,
			)

		val facts: String = heardAfter(failure).context["facts"].toString()

		listOf(
			"part=video_decoder",
			"ERROR_CODE_DECODING_FAILED",
			"output buffer was lost",
			"hvc1.2.4.L150.B0",
			"3840x2160",
			"Android",
		).forEach { expected -> assertTrue(expected in facts, "$expected not in $facts") }
	}

	@Test
	fun anAudioRendererThatReportsADecodeFailureNamesTheSoundDecoder() {
		val failure =
			ExoPlaybackException.createForRenderer(
				IllegalStateException("invalid audio frame"),
				"MediaCodecAudioRenderer",
				1,
				Format.Builder().setSampleMimeType(MimeTypes.AUDIO_AAC).build(),
				C.FORMAT_HANDLED,
				null,
				false,
				PlaybackException.ERROR_CODE_DECODING_FAILED,
			)
		val ending = heardAfter(failure)
		assertEquals("core:media/decode-fatal-all", ending.code)
		assertEquals(ReasonCode.MEASURED_DECODE_ERROR, ending.reason)
		assertEquals(Part.SOUND_DECODER, ending.part)
	}

	@Test
	fun aFailedDecodeThatNamesNoStreamNamesNoPart() {
		val failure = PlaybackException("decoding failed", null, PlaybackException.ERROR_CODE_DECODING_FAILED)

		val facts: String = heardAfter(failure).context["facts"].toString()

		assertTrue("part=" !in facts, "the picture is never the default: $facts")
	}
}
