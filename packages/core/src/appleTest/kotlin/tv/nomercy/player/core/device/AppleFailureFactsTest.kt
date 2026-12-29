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
import platform.AVFoundation.AVFoundationErrorDomain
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

		assertEquals(Part.SOUND_DECODER, appleFailure(error.copy(audioOnly = true)).facts?.part)
		assertEquals(Part.VIDEO_DECODER, appleFailure(error).facts?.part)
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
