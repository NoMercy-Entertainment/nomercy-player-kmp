// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import platform.AVFoundation.AVErrorDecodeFailed
import platform.AVFoundation.AVErrorDecoderNotFound
import platform.AVFoundation.AVErrorFormatUnsupported
import platform.AVFoundation.AVFoundationErrorDomain
import platform.AVFoundation.AVMediaTypeAudio
import platform.Foundation.NSURLErrorDomain
import platform.Foundation.NSURLErrorHTTPTooManyRedirects
import tv.nomercy.player.core.errors.CoreErrorCodes
import tv.nomercy.player.core.ports.EngineFailure
import kotlin.test.Test
import kotlin.test.assertEquals

/** Every failure of the Apple engine says why, and keeps what the platform answered. */
class AppleFailureFactsTest {
	@Test
	fun audioDecodeFailureNamesTheSoundDecoder() {
		val error = AppleError(AVFoundationErrorDomain, AVErrorDecodeFailed)

		assertEquals(Part.SOUND_DECODER, appleFailure(error.copy(mediaType = AVMediaTypeAudio)).facts?.part)
		assertEquals(Part.VIDEO_DECODER, appleFailure(error.copy(text = "video decoder")).facts?.part)
		assertEquals(null, appleFailure(error).facts?.part)
		assertEquals(ReasonCode.UNEXPLAINED_ERROR, appleFailure(error).reason)
	}

	@Test
	fun aRefusedSoundFormatNamesTheSoundReasonToo() {
		val error = AppleError(AVFoundationErrorDomain, AVErrorDecoderNotFound, mediaType = AVMediaTypeAudio)
		val missing = appleFailure(error)
		assertEquals(Part.SOUND_DECODER, missing.part)
		assertEquals(Part.SOUND_DECODER, missing.facts?.part)
		assertEquals(ReasonCode.SOUND_CODEC_MISSING, missing.reason)
		val unsupported = appleFailure(error.copy(code = AVErrorFormatUnsupported))
		assertEquals(ReasonCode.SOUND_COMBINATION_UNSUPPORTED, unsupported.reason)
		assertEquals(ReasonCode.UNEXPLAINED_ERROR, appleFailure(error.copy(mediaType = null)).reason)
	}

	@Test
	fun aSoundDecoderNamedByThePlatformIsNotTheVideoDecoder() {
		val error = AppleError(AVFoundationErrorDomain, AVErrorDecodeFailed, underlying = "AudioToolboxErrorDomain -1")
		assertEquals(Part.SOUND_DECODER, appleFailure(error).facts?.part)
	}

	@Test
	fun aRedirectLoopIsAFaultOfTheServer() {
		val failure: EngineFailure = appleFailure(AppleError(NSURLErrorDomain, NSURLErrorHTTPTooManyRedirects))

		assertEquals(ReasonCode.SERVER_ERROR, failure.reason)
	}

	@Test
	fun onlyARefusedFormatIsFromStart() {
		val refused = appleFailure(AppleError(AVFoundationErrorDomain, AVErrorDecoderNotFound))
		val stopped = appleFailure(AppleError(AVFoundationErrorDomain, AVErrorDecodeFailed))

		assertEquals(true to false, refused.isFromStart to stopped.isFromStart)
	}

	@Test
	fun theWordsOfThePlatformAreKeptWithoutSignInData() {
		val failure: EngineFailure =
			appleFailure(
				AppleError(
					AVFoundationErrorDomain,
					AVErrorDecodeFailed,
					text = "Cannot decode https://films.test/a.mp4?token=secret",
					underlying = "NSOSStatusErrorDomain -12909",
				),
			)

		assertEquals(
			"Cannot decode https://films.test/a.mp4?*** (NSOSStatusErrorDomain -12909)",
			failure.facts?.platform?.text,
		)
	}

	@Test
	fun anHdrFilmThatCannotBeShownSaysTheScreenHasNoHdr() {
		val failure: EngineFailure = hdrFailure()

		assertEquals(CoreErrorCodes.HDR_UNPLAYABLE to ReasonCode.SCREEN_NO_HDR, failure.code to failure.reason)
	}

	@Test
	fun anAddressThatDoesNotReadSaysTheSourceIsMissing() {
		assertEquals(ReasonCode.SOURCE_MISSING, addressFailure().reason)
	}
}
