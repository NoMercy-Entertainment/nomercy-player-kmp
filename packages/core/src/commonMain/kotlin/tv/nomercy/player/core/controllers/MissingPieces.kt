// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import tv.nomercy.player.core.device.ReasonCode
import tv.nomercy.player.core.errors.CoreErrorCodes
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.player.RecoveryLimits
import tv.nomercy.player.core.ports.EngineFailure
import tv.nomercy.player.core.ports.LostPiece
import tv.nomercy.player.core.ports.MediaBackend

/** Where a source with a piece that is not there goes on. Web's rule. */
internal class MissingPieces {
	private var itemId: String? = null
	private var inARow = 0
	private var last = LostPiece(0.0, 0.0)

	/** The place to go on at. Null: nothing is left, or too many are gone one after the other. */
	fun next(
		item: String,
		piece: LostPiece,
		duration: Double,
		limits: RecoveryLimits,
	): Double? {
		val follows: Boolean = piece.startSeconds >= last.startSeconds && piece.startSeconds <= last.endSeconds + GAP_S
		if (item != itemId || !follows) inARow = 0
		itemId = item
		last = piece
		inARow += 1
		// Going on past the last piece would read as a source that played out.
		val isPastEnd: Boolean = duration > 0.0 && piece.endSeconds >= duration - GAP_S
		return piece.endSeconds.takeUnless { isPastEnd || inARow >= limits.missingPiecesInARow }
	}
}

private const val GAP_S = 0.5

/** A refused piece can be ahead of the picture. Keep the boundary across seeks, only for this load. */
internal class MissingTail(
	private val ctx: PlayerContext,
) {
	private var load: Int? = null
	private var boundary: Double? = null
	private var failed = false

	init {
		ctx.on(CoreEvents.Seeked) { seek ->
			if (load == ctx.loadsRequested && seek.time < (boundary ?: 0.0)) {
				if (failed) ctx.gaveUp = null
				failed = false
			}
		}
	}

	fun includes(piece: LostPiece): Boolean {
		val gap = boundary ?: return false
		return load == ctx.loadsRequested && piece.startSeconds >= gap
	}

	fun remember(at: Double?) {
		if (load != ctx.loadsRequested) {
			load = ctx.loadsRequested
			boundary = null
			failed = false
		}
		if (at != null) boundary = minOf(boundary ?: at, at)
	}

	fun reached(
		backend: MediaBackend,
		ended: Boolean,
	): Boolean {
		if (load != ctx.loadsRequested) return false
		val position = backend.currentTime()
		val endedShort = ended && position + GAP_S < backend.duration()
		if (endedShort && boundary == null) boundary = position
		val gap = boundary ?: return false
		return failed || ended || position >= gap
	}

	fun finish(backend: MediaBackend): EngineFailure? {
		if (failed) return null
		failed = true
		backend.pause()
		return EngineFailure(CoreErrorCodes.MEDIA_ABSENT, 0, ReasonCode.SOURCE_MISSING).also { it.isFinal = true }
	}
}
