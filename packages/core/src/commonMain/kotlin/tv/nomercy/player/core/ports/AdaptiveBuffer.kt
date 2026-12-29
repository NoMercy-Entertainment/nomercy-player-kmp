// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

internal const val BANDWIDTH_SHARE_TO_MOVE_UP = 0.70
internal const val BANDWIDTH_SHARE_TO_STAY = 0.95
private const val BUFFER_LOW_SECONDS = 3.0
private const val BUFFER_FULL_SECONDS = 9.0
private const val BUFFERED_UP_SHARE = 0.86
private const val PIECES_TO_KEEP = 2
private const val REQUESTS_FOR_FIRST_PIECE = 2
private const val MIN_HEIGHT_RATIO = 1.1
private const val REPLACEMENT_INTERVAL_MS = 24_000L

/** Playout seconds, piece duration, first-byte wait and rates in bits per second. Zero means unmeasured. */
internal data class BufferSample(
	val seconds: Double,
	val duration: Double,
	val wait: Double,
	val bandwidth: Double,
	val latest: Double? = null,
)

internal data class BufferLevel(
	val height: Int,
	val bitrate: Int,
)

internal fun bandwidthShareToMoveUp(seconds: Double): Double {
	if (seconds.isNaN() || seconds <= BUFFER_LOW_SECONDS) return BANDWIDTH_SHARE_TO_MOVE_UP
	if (seconds >= BUFFER_FULL_SECONDS) return BUFFERED_UP_SHARE
	val progress: Double = (seconds - BUFFER_LOW_SECONDS) / (BUFFER_FULL_SECONDS - BUFFER_LOW_SECONDS)
	return BANDWIDTH_SHARE_TO_MOVE_UP + progress * (BUFFERED_UP_SHARE - BANDWIDTH_SHARE_TO_MOVE_UP)
}

internal fun bandwidthShareToStay(
	sample: BufferSample,
	bitrate: Int,
): Double {
	val latest: Double = sample.latest ?: return BANDWIDTH_SHARE_TO_STAY
	if (!sample.canMeasure() || latest <= 0) return BANDWIDTH_SHARE_TO_STAY
	val share: Double = (sample.seconds - BUFFER_LOW_SECONDS - sample.wait) / sample.duration
	return if (minOf(latest, sample.bandwidth) * share >= bitrate) {
		maxOf(BANDWIDTH_SHARE_TO_STAY, share)
	} else {
		BANDWIDTH_SHARE_TO_STAY
	}
}

private fun BufferSample.canMeasure(): Boolean = bandwidth.isFinite() && bandwidth > 0 && duration > 0

internal fun bufferToKeep(
	sample: BufferSample,
	current: BufferLevel,
	next: BufferLevel?,
	metered: Boolean = false,
	replaced: Boolean = false,
): Double? {
	val blocked: Boolean = metered || replaced
	if (blocked || next == null) return null
	if (!sample.canMeasure() || !next.improves(current)) return null
	val cost: Double = next.bitrate / sample.bandwidth
	val load: Double = REQUESTS_FOR_FIRST_PIECE * sample.wait + sample.duration * cost
	val reserve: Double = maxOf(PIECES_TO_KEEP * sample.duration, load)
	// The engine checks affordability again after shortening the queue.
	val keep: Double =
		if (cost <= bandwidthShareToMoveUp(reserve)) reserve else maxOf(reserve, BUFFER_FULL_SECONDS)
	return keep.takeIf { sample.seconds > keep && cost <= bandwidthShareToMoveUp(sample.seconds) }
}

private fun BufferLevel.improves(current: BufferLevel): Boolean {
	val taller: Boolean = current.height > 0 && height >= current.height * MIN_HEIGHT_RATIO
	val richer: Boolean = current.bitrate > 0 && bitrate > current.bitrate
	return taller && richer
}

/** Repeated queue checks are not a drop. Only completed pictures can reopen a height. */
internal class BufferReplacements {
	private enum class State { REQUESTED, REACHED, DROPPED }

	private class Replacement(
		val time: Long,
		var state: State = State.REQUESTED,
	)

	private val byHeight: MutableMap<Int, Replacement> = mutableMapOf()

	fun request(
		height: Int,
		timeMs: Long,
	) {
		byHeight[height] = Replacement(timeMs)
	}

	fun observe(height: Int) {
		if (height <= 0) return
		for ((target, replacement) in byHeight) {
			if (height >= target) {
				replacement.state = State.REACHED
			} else if (replacement.state == State.REACHED) {
				replacement.state = State.DROPPED
			}
		}
	}

	fun blocked(
		height: Int,
		timeMs: Long,
	): Boolean {
		val last: Replacement = byHeight[height] ?: return false
		return last.state != State.DROPPED || timeMs - last.time < REPLACEMENT_INTERVAL_MS
	}
}
