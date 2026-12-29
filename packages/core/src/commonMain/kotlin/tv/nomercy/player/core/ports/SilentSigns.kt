// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import tv.nomercy.player.core.device.Part
import tv.nomercy.player.core.device.ReasonCode
import tv.nomercy.player.core.errors.CoreErrorCodes

// What an engine finds where its platform stays silent, said the same way by every engine.
internal const val EMPTY_PLAYLIST_CODE: String = "core:media/empty-playlist"
internal const val PROTECTED_FILE_CODE: String = "core:media/no-key"

/** A part of the file that is lost while playback goes on. */
internal data class Damage(
	val atSeconds: Double,
	val part: Part? = Part.VIDEO_DECODER,
)

internal data class SkippedPiece(
	val isLast: Boolean,
	val atSeconds: Double? = null,
)

internal const val PIECE_GAP_SECONDS: Double = 0.5

internal fun endsShort(
	position: Double,
	duration: Double,
): Boolean = duration.isFinite() && position + PIECE_GAP_SECONDS < duration

internal fun missingEndFailure(): EngineFailure =
	EngineFailure(CoreErrorCodes.MEDIA_ABSENT, 0, ReasonCode.SOURCE_MISSING).also { it.isFinal = true }

/** A finished playlist that names no piece. It stays so, so no reload helps. */
internal fun emptyPlaylistFailure(): EngineFailure =
	finalFailure(EMPTY_PLAYLIST_CODE, ReasonCode.SOURCE_CORRUPT)

/** An encrypted file with no key. */
internal fun protectedFileFailure(): EngineFailure =
	finalFailure(PROTECTED_FILE_CODE, ReasonCode.SOURCE_PROTECTED)

internal const val STUCK_PICTURE_CODE: String = "core:media/stalled"

/** The picture stands although the engine has nothing left to ask for. */
internal fun stuckPictureFailure(): EngineFailure =
	finalFailure(STUCK_PICTURE_CODE, ReasonCode.SOURCE_CORRUPT)

private fun finalFailure(
	code: String,
	reason: ReasonCode,
): EngineFailure {
	val failure = EngineFailure(code, httpStatus = 0, reason)
	failure.part = Part.CONTAINER
	failure.isFinal = true
	return failure
}

private const val END_TAG = "#EXT-X-ENDLIST"
private val PIECE_TAGS: List<String> = listOf("#EXTINF:", "#EXT-X-PART:")

internal fun isGrowingPlaylist(text: String): Boolean = END_TAG !in text && PIECE_TAGS.any { it in text }

// One without its end mark is still being made.
internal fun isEmptyPlaylist(text: String): Boolean {
	val finished = END_TAG in text && "#EXT-X-STREAM-INF:" !in text
	return finished && PIECE_TAGS.none { it in text }
}
