// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.scenarios

import tv.nomercy.player.core.device.Part
import tv.nomercy.player.core.device.ReasonCode

/** A failure as a native engine's mapping hands it to the player. */
internal class Said(
	val word: String,
	val status: Int,
	val reason: ReasonCode,
	val part: Part? = null,
	/** Loading again does not repair it, as the engine's mapping marks it. */
	val isFinal: Boolean = false,
	/** The engine names the missing piece, so the player steps over it. */
	val isPieceLost: Boolean = false,
	/** The engine says it is ready first and fails after that. */
	val isAfterReady: Boolean = false,
	/** The engine jumps past the damage by itself and only tells it: no error, no reload. */
	val isPlayedOver: Boolean = false,
)

/** A fact of a scenario: what fails, and the answer of the server when there was one. */
internal data class Fact(
	val what: String,
	val status: Int = 0,
)

private const val PLAYLIST = "playlist"
private val PLAYLIST_REFUSED = Fact(PLAYLIST, status = 403)
private val MISSING = Fact(PLAYLIST, status = 404)
private val SERVER_ERROR = Fact(PLAYLIST, status = 500)

private fun missing(word: String) = Said(word, MISSING.status, ReasonCode.SOURCE_MISSING, Part.SERVER)

private fun serverError(word: String) = Said(word, SERVER_ERROR.status, ReasonCode.SERVER_ERROR, Part.SERVER)

private val EMPTY_PLAYLIST = Fact("empty_playlist")
private val PICTURE = Fact("picture")
private val SOUND = Fact("sound")
private val PIECE_MISSING = Fact("piece", status = 404)
private val LINE_LOST = Fact("piece")

internal fun Fact.lasts(): Boolean = this in setOf(PLAYLIST_REFUSED, MISSING, EMPTY_PLAYLIST, SOUND)

private fun emptyPlaylist(ready: Boolean) =
	Said("core:media/empty-playlist", 0, ReasonCode.SOURCE_CORRUPT, Part.CONTAINER, isFinal = true, isAfterReady = ready)

private const val REFUSED_BY_EXO = "ERROR_CODE_IO_BAD_HTTP_STATUS"
private const val UNDECODED_BY_EXO = "ERROR_CODE_DECODING_FAILED"
private const val UNDECODED_BY_AVPLAYER = "AVFoundationErrorDomain -11821"
private const val NOT_LOADED_BY_MPV = "loading failed"

/** What each engine's mapping yields; a fact an engine cannot say is not in its table. */
internal enum class Engine(
	answers: Map<Fact, Said>,
) {
	EXO(
		mapOf(
			MISSING to missing("core:stream/media-absent"),
			SERVER_ERROR to serverError(REFUSED_BY_EXO),
			// Media3 reports ready before either, measured on an Android TV.
			PLAYLIST_REFUSED to
				Said(REFUSED_BY_EXO, 403, ReasonCode.ACCESS_DENIED, Part.SERVER, isFinal = true, isAfterReady = true),
			EMPTY_PLAYLIST to emptyPlaylist(ready = true),
			PICTURE to Said(UNDECODED_BY_EXO, 0, ReasonCode.MEASURED_DECODE_ERROR, Part.VIDEO_DECODER),
			SOUND to Said(UNDECODED_BY_EXO, 0, ReasonCode.MEASURED_DECODE_ERROR, Part.SOUND_DECODER),
			PIECE_MISSING to
				Said("core:stream/media-absent", 404, ReasonCode.SOURCE_MISSING, Part.SERVER, isPieceLost = true),
			LINE_LOST to
				Said("ERROR_CODE_IO_NETWORK_CONNECTION_FAILED", 0, ReasonCode.NETWORK_UNREACHABLE, Part.LINE),
		),
	),

	/** AVError names no track, so a sound that cannot be decoded blames the picture decoder. */
	AVPLAYER(
		mapOf(
			MISSING to missing("CoreMediaErrorDomain -12938"),
			SERVER_ERROR to serverError("CoreMediaErrorDomain"),
			PLAYLIST_REFUSED to
				Said("CoreMediaErrorDomain -12660", 403, ReasonCode.ACCESS_DENIED, Part.SERVER, isFinal = true),
			EMPTY_PLAYLIST to emptyPlaylist(ready = false),
			PICTURE to Said(UNDECODED_BY_AVPLAYER, 0, ReasonCode.MEASURED_DECODE_ERROR, Part.VIDEO_DECODER),
			SOUND to Said(UNDECODED_BY_AVPLAYER, 0, ReasonCode.MEASURED_DECODE_ERROR, Part.VIDEO_DECODER),
			PIECE_MISSING to Said("CoreMediaErrorDomain -12938", 404, ReasonCode.SOURCE_MISSING, Part.SERVER),
			LINE_LOST to Said("NSURLErrorDomain -1009", 0, ReasonCode.NETWORK_UNREACHABLE, Part.LINE),
		),
	),

	/** A damaged picture plays on to the end in libmpv, measured; only its log tells it. */
	MPV(
		mapOf(
			MISSING to missing(NOT_LOADED_BY_MPV),
			SERVER_ERROR to serverError(NOT_LOADED_BY_MPV),
			PLAYLIST_REFUSED to
				Said(NOT_LOADED_BY_MPV, 403, ReasonCode.ACCESS_DENIED, Part.SERVER, isFinal = true),
			EMPTY_PLAYLIST to emptyPlaylist(ready = false),
			PICTURE to
				Said(
					"core:media/decode-skip",
					0,
					ReasonCode.MEASURED_DECODE_ERROR,
					Part.VIDEO_DECODER,
					isPlayedOver = true,
				),
			PIECE_MISSING to Said(NOT_LOADED_BY_MPV, 404, ReasonCode.SOURCE_MISSING, Part.SERVER),
			LINE_LOST to Said(NOT_LOADED_BY_MPV, 0, ReasonCode.NETWORK_UNREACHABLE, Part.LINE),
		),
	),
	;

	val says: Map<Fact, Said> = answers + (Fact(PLAYLIST) to answers.getValue(LINE_LOST))
}
