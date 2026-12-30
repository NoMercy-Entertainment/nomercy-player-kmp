// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

// The ladder samples cache speed every poll. Other readers still get mpv's instantaneous rate.
internal class MpvLadderInput(
	private val backend: VideoBackend,
	private val pollMs: Long,
) : VideoBackend by backend {
	private var rates = PieceRates()

	@Synchronized
	fun reset() {
		rates = PieceRates()
	}

	@Synchronized
	override fun bandwidthEstimate(): Int {
		val current = backend.bandwidthEstimate()
		if (current == 0) return 0
		val bytes = current * pollMs / BITS_PER_BYTE / MILLIS_PER_SECOND
		rates.record(bytes, pollMs)
		// React to a drop immediately, but require sustained headroom for an upgrade.
		return minOf(current, rates.bandwidth?.toInt() ?: current)
	}

	private companion object {
		const val BITS_PER_BYTE = 8
		const val MILLIS_PER_SECOND = 1_000
	}
}
