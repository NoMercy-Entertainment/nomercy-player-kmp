// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.chrome

import tv.nomercy.player.core.errors.CoreErrorCodes

/** Viewer-facing text for the backend's raw error code. */
public object PlaybackErrorMessage {
	/** The sentence for a failure: by its own code, then by its text, then by its code family. */
	public fun forError(
		code: String?,
		message: String?,
	): String =
		code?.let { BY_CODE[it] }
			?: byText(message.orEmpty().lowercase())
			?: code?.let(::byFamily)
			?: UNKNOWN

	internal fun hasWordsFor(code: String): Boolean = code in BY_CODE

	private fun byFamily(code: String): String? =
		BY_FAMILY[code.substringBefore('/')] ?: BY_FAMILY[code.substringBefore(':')]

	// A decoder error can mention the network that supplied its input.
	private fun byText(message: String): String? =
		when {
			message.containsAny("exceeds_capabilities", "codec", "decoder") -> CANNOT_PLAY
			message.containsAny("network", "timeout", "connection") -> NETWORK
			message.containsAny("format", "unsupported", "invalid") -> CANNOT_PLAY
			message.containsAny("drm", "license", "decrypt") -> PROTECTED
			message.containsAny("source", "no media") -> CANNOT_PLAY
			else -> null
		}

	private fun String.containsAny(vararg needles: String): Boolean = needles.any { contains(it) }

	private const val CANNOT_PLAY = "This video file cannot be played."
	private const val NETWORK =
		"This video cannot be played because of a problem with your internet connection."
	private const val PROTECTED =
		"There was a problem providing access to protected content."
	private const val UNKNOWN = "Unknown error"
	private const val NOT_LOADED = "The video source could not be loaded."
	private const val NOT_SUPPORTED = "Error loading media. The video source is not supported."
	private const val AUDIO_FAILED = "Audio rendering failed. The audio format may not be supported."
	private const val EXCEEDS_CAPABILITIES =
		"This video file cannot be played. The format exceeds device capabilities."
	private const val PLAYER_FAILED = "The player could not play this video."

	// For a code whose last part is filled in at run time, so the table cannot name it.
	private val BY_FAMILY: Map<String, String> =
		mapOf(
			"core:lifecycle" to PLAYER_FAILED,
			"core:not-implemented" to "This player cannot do that.",
			"plugin" to PLAYER_FAILED,
		)

	// Keep names here because Media3 is Android-only and this code is common.
	private val BY_CODE: Map<String, String> =
		mapOf(
			CoreErrorCodes.MEDIA_ABSENT to NOT_LOADED,
			"ERROR_CODE_IO_UNSPECIFIED" to "This video cannot be played because of a problem with the source.",
			"ERROR_CODE_IO_NETWORK_CONNECTION_FAILED" to NETWORK,
			"ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT" to "Network timeout. Please check your internet connection.",
			"ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE" to NOT_SUPPORTED,
			"ERROR_CODE_IO_BAD_HTTP_STATUS" to NOT_LOADED,
			"ERROR_CODE_IO_FILE_NOT_FOUND" to NOT_LOADED,
			"ERROR_CODE_PARSING_CONTAINER_MALFORMED" to CANNOT_PLAY,
			"ERROR_CODE_PARSING_MANIFEST_MALFORMED" to CANNOT_PLAY,
			"ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED" to NOT_SUPPORTED,
			"ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED" to NOT_SUPPORTED,
			"ERROR_CODE_DECODER_INIT_FAILED" to "Decoder initialization failed. The video format may not be supported.",
			"ERROR_CODE_DECODER_QUERY_FAILED" to "Decoder query failed. The video codec may not be supported.",
			"ERROR_CODE_DECODING_FAILED" to "This video file cannot be played due to a decoder error.",
			"ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES" to EXCEEDS_CAPABILITIES,
			"ERROR_CODE_DECODING_FORMAT_UNSUPPORTED" to CANNOT_PLAY,
			"ERROR_CODE_AUDIO_TRACK_INIT_FAILED" to AUDIO_FAILED,
			"ERROR_CODE_AUDIO_TRACK_WRITE_FAILED" to AUDIO_FAILED,
			"ERROR_CODE_DRM_UNSPECIFIED" to PROTECTED,
			"ERROR_CODE_DRM_SCHEME_UNSUPPORTED" to PROTECTED,
			"ERROR_CODE_DRM_PROVISIONING_FAILED" to "DRM provisioning failed.",
			"ERROR_CODE_DRM_CONTENT_ERROR" to "Content decryption failed.",
			"ERROR_CODE_DRM_LICENSE_ACQUISITION_FAILED" to "DRM license acquisition failed.",
		) + CODE_WORDS
}
