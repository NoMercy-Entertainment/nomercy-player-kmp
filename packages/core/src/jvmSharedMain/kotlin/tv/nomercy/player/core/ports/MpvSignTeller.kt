// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import kotlinx.coroutines.runBlocking
import tv.nomercy.player.core.device.Part
import tv.nomercy.player.core.device.isProtectedMp4
import java.util.concurrent.ConcurrentLinkedQueue

/** What the signs of mpv's log mean for the player: a warning, or the end of the file. */
internal class MpvSignTeller(
	private val bus: StringEventBus,
	private val source: () -> Pair<String, Map<String, String>>?,
	private val position: () -> Double,
	private val stop: () -> Unit,
) {
	private val signs = MpvSigns()

	// Found on the pump's thread, told on the poll's, which `release` waits for.
	private val pending = ConcurrentLinkedQueue<MpvSign>()

	val isLineAway: Boolean get() = signs.isLineAway

	fun restart() {
		signs.restart()
		pending.clear()
	}

	fun heard(
		prefix: String,
		text: String,
	) {
		signs.take(prefix, text)?.let(pending::add)
	}

	fun dataCameBack() {
		signs.dataCameBack()
	}

	// mpv calls it an unknown format. Only its log says the playlist names no piece.
	fun endedAsEmptyPlaylist(message: () -> String): Boolean {
		if (!signs.isPlaylistEmpty) return false
		bus.announce(message(), emptyPlaylistFailure())
		return true
	}

	fun tellPending(
		lastSequence: Long?,
		limit: Int,
	): MpvSign.PieceLost? {
		while (true) {
			val sign = pending.poll() ?: return null
			if (sign is MpvSign.PieceLost && sign.inARow >= limit) return sign
			when (sign) {
				is MpvSign.PieceLost ->
					bus.emit(CanonicalBackendEvent.SOURCE_PIECE_LOST, SkippedPiece(sign.isLast(lastSequence)))
				is MpvSign.Damaged -> tellDamage(sign.part)
			}
		}
	}

	// An encrypted file with no key reads as damage: mpv decodes the scrambled samples to the end.
	private fun tellDamage(part: Part) {
		val asked: Pair<String, Map<String, String>>? = source()
		val isProtected: Boolean =
			asked != null &&
				runBlocking {
					isProtectedMp4 { from, length -> readSourceBytes(asked.first, asked.second, from, length) }
				}
		if (source() !== asked) return
		if (!isProtected) {
			bus.emit(CanonicalBackendEvent.SOURCE_DAMAGED, Damage(position(), part))
			return
		}
		stop()
		bus.announce("mpv cannot decrypt this file", protectedFileFailure())
	}
}
