// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import kotlin.math.pow

private const val BITS_PER_BYTE = 8
private const val MILLIS_PER_SECOND = 1_000L
private const val FAST_HALF_LIFE_MS = 3_000.0
private const val SLOW_HALF_LIFE_MS = 4_000.0

// HLS can put a different request for the same position back in the queue.
internal class PieceCancellations {
	private val canceled = mutableMapOf<Long, Int>()

	fun allow(
		startUs: Long,
		bitrate: Int,
	): Boolean {
		if (startUs in canceled) return false
		canceled[startUs] = bitrate
		return true
	}

	fun completed(
		startUs: Long,
		bitrate: Int,
	) {
		val previous: Int = canceled[startUs] ?: return
		if (bitrate in 1 until previous) canceled.remove(startUs)
	}
}

internal class PieceRates {
	private val fast = WeightedRate(FAST_HALF_LIFE_MS)
	private val slow = WeightedRate(SLOW_HALF_LIFE_MS)
	var bandwidth: Double? = null
		private set
	var latest: Double? = null
		private set

	fun record(
		bytes: Long,
		elapsedMs: Long,
	) {
		if (bytes <= 0L || elapsedMs <= 0L) return
		val rate: Double = bytes.toDouble() * BITS_PER_BYTE * MILLIS_PER_SECOND / elapsedMs
		latest = rate
		bandwidth = minOf(fast.add(rate, elapsedMs), slow.add(rate, elapsedMs))
	}

	private class WeightedRate(
		private val halfLifeMs: Double,
	) {
		private var sum = 0.0
		private var weight = 0.0

		fun add(
			rate: Double,
			elapsedMs: Long,
		): Double {
			val remaining: Double = 0.5.pow(elapsedMs / halfLifeMs)
			sum = remaining * sum + (1 - remaining) * rate
			weight = remaining * weight + (1 - remaining)
			return sum / weight
		}
	}
}

/** Less than this says more about the wait for the first byte than about the line. */
private const val ENOUGH_BYTES = 512L * 1024

/** After this long even a few bytes tell that the line is slow. */
private const val ENOUGH_MS = 1_500L

/** A piece that is loading now. */
public data class LoadingPiece(
	/** In bits per second. */
	val bitrate: Int,
	val durationSeconds: Double,
	/** Playback that is ready before this piece is needed. */
	val bufferedAheadSeconds: Double,
	val loadedBytes: Long = 0L,
)

/**
 * The speed of the line, known while a piece is still loading. An average over finished pieces keeps
 * saying "fast" long after the line dropped.
 */
public class LineRate {
	private var loads: Int = 0
	private var sinceMs: Long = 0L
	private var bytes: Long = 0L
	private var lastByteMs: Long = 0L
	private var shortBytes: Long = 0L
	private var shortMs: Long = 0L
	private var previous: Long? = null

	// A single burst cannot overrule the long average. A drop takes effect immediately.
	internal fun estimate(average: Long): Long? = bitrate?.let { minOf(it, maxOf(average, previous ?: 0L)) }

	/** In bits per second. Null until enough was loaded. */
	public var bitrate: Long? = null
		private set

	public fun started(nowMs: Long) {
		if (loads == 0) startCount(nowMs)
		loads += 1
	}

	public fun received(
		count: Int,
		nowMs: Long,
	) {
		bytes += count
		lastByteMs = nowMs
		if (bytes < ENOUGH_BYTES && nowMs - sinceMs < ENOUGH_MS) return
		record(rateAt(nowMs))
		startCount(nowMs)
	}

	public fun ended() {
		loads = (loads - 1).coerceAtLeast(0)
		if (loads != 0 || bytes == 0L) return
		// Low renditions can finish every request below both thresholds. Count only active time.
		shortBytes += bytes
		shortMs += lastByteMs - sinceMs
		if (shortBytes >= ENOUGH_BYTES || shortMs >= ENOUGH_MS) {
			record(shortBytes * BITS_PER_BYTE * MILLIS_PER_SECOND / shortMs.coerceAtLeast(1L))
		}
		bytes = 0L
	}

	private fun record(rate: Long) {
		previous = bitrate
		bitrate = rate
		shortBytes = 0L
		shortMs = 0L
	}

	/**
	 * Whether playback stands still before this piece is in, at the speed of this moment. A smaller
	 * version then has to replace it.
	 */
	public fun isTooSlowFor(
		piece: LoadingPiece,
		nowMs: Long,
	): Boolean = slowRateFor(piece, nowMs) != null

	internal fun slowRateFor(
		piece: LoadingPiece,
		nowMs: Long,
	): Long? {
		val isSilent: Boolean = loads > 0 && nowMs - sinceMs >= ENOUGH_MS
		val rate: Long = (if (isSilent) rateAt(nowMs) else bitrate) ?: return null
		// A line that carries this version gets no smaller one chosen, so letting go only loads the same
		// piece again. A resume lands inside a piece, where nothing is ready before it.
		if (rate >= piece.bitrate) return null
		val bitsToCome: Double = piece.bitrate * piece.durationSeconds - piece.loadedBytes * BITS_PER_BYTE
		return rate.takeIf { bitsToCome > rate * piece.bufferedAheadSeconds }
	}

	private fun startCount(nowMs: Long) {
		sinceMs = nowMs
		bytes = 0L
	}

	private fun rateAt(nowMs: Long): Long = bytes * BITS_PER_BYTE * MILLIS_PER_SECOND / (nowMs - sinceMs).coerceAtLeast(1L)
}
