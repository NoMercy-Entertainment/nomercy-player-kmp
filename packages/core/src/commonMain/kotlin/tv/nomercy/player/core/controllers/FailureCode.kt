// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import tv.nomercy.player.core.device.REASON_CODES
import tv.nomercy.player.core.device.ReasonCode
import tv.nomercy.player.core.errors.CoreErrorCodes

// The web's old spelling for an element error it cannot classify. It shipped here, so apps match on it.
private const val UNCLASSIFIED_ENGINE_FAILURE = "media/decode-fatal-all"

// The code the web gives when a playlist never arrived.
private const val PLAYLIST_FAILED = "core:stream/playlist"

private const val HTTP_FORBIDDEN = 403

private val PLAYLIST_ENDINGS: List<String> = listOf(".m3u8", ".mpd")

private val CANNOT_PLAY_HERE: Set<ReasonCode> =
	listOf("codec", "property", "combination").flatMap { REASON_CODES.getValue(it) }.toSet() -
		ReasonCode.MEASURED_NO_SOUND

internal fun isPlaylistUrl(url: String): Boolean {
	val path: String = url.substringBefore('?').substringBefore('#').lowercase()
	return PLAYLIST_ENDINGS.any(path::endsWith)
}

/** The web's code for a failure the engine gave none. */
internal fun unnamedFailureCode(
	reason: ReasonCode?,
	httpStatus: Int = 0,
): String =
	when {
		reason in CANNOT_PLAY_HERE || reason == ReasonCode.SOURCE_CORRUPT -> CoreErrorCodes.DECODE_FATAL_ALL
		reason == ReasonCode.ACCESS_DENIED && httpStatus == HTTP_FORBIDDEN -> CoreErrorCodes.FORBIDDEN
		reason == ReasonCode.SERVER_ERROR -> CoreErrorCodes.STREAM_SERVER_ERROR
		reason == ReasonCode.SOURCE_MISSING -> CoreErrorCodes.MEDIA_ABSENT
		else -> UNCLASSIFIED_ENGINE_FAILURE
	}

/** As [unnamedFailureCode], and a lost line is named by what was on screen when it went. */
internal fun endingFailureCode(
	reason: ReasonCode?,
	httpStatus: Int,
	hasPlayed: Boolean,
	url: String?,
): String =
	when {
		reason != ReasonCode.NETWORK_UNREACHABLE -> unnamedFailureCode(reason, httpStatus)
		hasPlayed -> STALLED_CODE
		url != null && isPlaylistUrl(url) -> PLAYLIST_FAILED
		else -> UNCLASSIFIED_ENGINE_FAILURE
	}
