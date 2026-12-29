// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import tv.nomercy.player.core.player.RecoveryLimits
import tv.nomercy.player.core.ports.LostPiece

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
