// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.chrome

import tv.nomercy.player.core.i18n.errorText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class PlaybackErrorMessageTest {
	@Test
	fun aCodelessFailureNeverGuessesFromEngineText() {
		val general = errorText(null)
		assertNotEquals("Unknown error", general)
		for (message in listOf(null, "Connection reset by peer", "MediaCodec decoder init failed")) {
			assertEquals(general, ChromeError(null, message).readable)
		}
	}

	@Test
	fun aCodeWinsOverMisleadingEngineText() {
		val code = "core:stream/media-absent"
		assertEquals(errorText(code), ChromeError(code, "Network timeout").readable)
	}

	@Test
	fun backendCodeNamesNeverShowUnknownError() {
		val codes =
			listOf(
				"core:stream/media-absent",
				"ERROR_CODE_IO_UNSPECIFIED",
				"ERROR_CODE_IO_NETWORK_CONNECTION_FAILED",
				"ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT",
				"ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE",
				"ERROR_CODE_IO_BAD_HTTP_STATUS",
				"ERROR_CODE_IO_FILE_NOT_FOUND",
				"ERROR_CODE_PARSING_CONTAINER_MALFORMED",
				"ERROR_CODE_PARSING_MANIFEST_MALFORMED",
				"ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED",
				"ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED",
				"ERROR_CODE_DECODER_INIT_FAILED",
				"ERROR_CODE_DECODER_QUERY_FAILED",
				"ERROR_CODE_DECODING_FAILED",
				"ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES",
				"ERROR_CODE_DECODING_FORMAT_UNSUPPORTED",
				"ERROR_CODE_AUDIO_TRACK_INIT_FAILED",
				"ERROR_CODE_AUDIO_TRACK_WRITE_FAILED",
				"ERROR_CODE_DRM_UNSPECIFIED",
				"ERROR_CODE_DRM_SCHEME_UNSUPPORTED",
				"ERROR_CODE_DRM_PROVISIONING_FAILED",
				"ERROR_CODE_DRM_CONTENT_ERROR",
				"ERROR_CODE_DRM_LICENSE_ACQUISITION_FAILED",
			)

		codes.forEach { code ->
			assertNotEquals("Unknown error", ChromeError(code, null).readable, code)
		}
	}
}
