// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.player.RecoveryLimits
import tv.nomercy.player.core.ports.EngineFailure
import tv.nomercy.player.core.ports.LostPiece
import tv.nomercy.player.core.ports.MediaBackend
import tv.nomercy.player.core.ports.PIECE_GAP_SECONDS
import tv.nomercy.player.core.ports.endsShort
import tv.nomercy.player.core.ports.missingEndFailure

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
		val follows = piece.startSeconds in last.startSeconds..(last.endSeconds + PIECE_GAP_SECONDS)
		if (item != itemId || !follows) inARow = 0
		itemId = item
		last = piece
		inARow += 1
		// Going on past the last piece would read as a source that played out.
		val isPastEnd: Boolean = duration > 0.0 && piece.endSeconds >= duration - PIECE_GAP_SECONDS
		return piece.endSeconds.takeUnless { isPastEnd || inARow >= limits.missingPiecesInARow }
	}
}

/** A refused piece can be ahead of the picture. Keep the boundary across seeks, only for this load. */
internal class MissingTail(
	private val ctx: PlayerContext,
) {
	private var load: Int? = null
	private var gap: LostPiece? = null
	private var failed = false
	val pausedAtGap: Boolean get() = failed && load == ctx.loadsRequested
	private var lastRefused = false

	// A new try by the viewer takes the source up again, so the gap answers again.
	init {
		ctx.on(CoreEvents.Seeked) { takeUpAgain() }
		ctx.on(CoreEvents.Play) { takeUpAgain() }
	}

	private fun takeUpAgain() {
		if (load != ctx.loadsRequested || !failed) return
		ctx.gaveUp = null
		failed = false
	}

	fun includes(piece: LostPiece): Boolean {
		val known = gap ?: return false
		return load == ctx.loadsRequested && piece.startSeconds >= known.startSeconds && piece.startSeconds < known.endSeconds
	}

	/** Null: the engine lost a piece and did not say where. */
	fun remember(
		lost: LostPiece?,
		isLast: Boolean = false,
	) {
		if (load != ctx.loadsRequested) {
			load = ctx.loadsRequested
			gap = null
			failed = false
			lastRefused = false
		}
		if (isLast) lastRefused = true
		if (lost == null) return
		val known = gap
		val touches = known != null && lost.startSeconds <= known.endSeconds && known.startSeconds <= lost.endSeconds
		gap =
			if (known != null && touches) {
				LostPiece(minOf(known.startSeconds, lost.startSeconds), maxOf(known.endSeconds, lost.endSeconds))
			} else {
				lost
			}
	}

	fun reached(
		backend: MediaBackend,
		ended: Boolean,
	): Boolean {
		if (load != ctx.loadsRequested) return false
		if (ended && lastRefused) return true
		val position = backend.currentTime()
		val duration = backend.duration()
		val endedShort = ended && endsShort(position, duration)
		if (endedShort && gap == null) gap = LostPiece(position, duration)
		return gap?.stops(position, duration, ended, endedShort) ?: false
	}

	private fun LostPiece.stops(
		position: Double,
		duration: Double,
		ended: Boolean,
		endedShort: Boolean,
	): Boolean {
		val toTheEnd = duration.isFinite() && endSeconds >= duration - PIECE_GAP_SECONDS
		val inside = position >= startSeconds && (toTheEnd || position < endSeconds)
		return inside || (ended && (toTheEnd || endedShort))
	}

	fun finish(backend: MediaBackend): EngineFailure? {
		if (failed) return null
		failed = true
		backend.pause()
		return missingEndFailure()
	}
}
