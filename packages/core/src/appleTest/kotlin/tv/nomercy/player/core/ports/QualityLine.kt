// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.TimeSource

private const val FAST_BYTES = 410_000
private const val SLOW_BYTES = 112_500

// LineTrackSelectionTest measures 3.28 and 0.9 Mbit/s. Its wavering profile
// alternates two 2 s transfers at each rate. Share one budget across requests.
internal enum class QualityLine {
	FAST,
	SLOW,
	DROP,
	WAVERING,
	;

	fun bytesPerSecond(
		piece: Int,
		elapsedMs: Long,
	): Int =
		when (this) {
			FAST -> FAST_BYTES
			SLOW -> SLOW_BYTES
			DROP -> if (piece < PIECES / 2) FAST_BYTES else SLOW_BYTES
			WAVERING -> if (elapsedMs / 4_000 % 2 == 0L) 125_000 else 195_000
		}
}

internal class QualityThrottle(
	private val line: QualityLine,
) {
	private val clock by lazy { TimeSource.Monotonic.markNow() }
	private val lock = Mutex()
	private var due = 0.0

	suspend fun pace(
		piece: Int,
		bytes: Int,
	) {
		lock.withLock {
			val now = clock.elapsedNow().inWholeMicroseconds
			val interval = bytes * 1_000_000.0 / line.bytesPerSecond(piece, now / 1_000)
			due = maxOf(due, now - interval) + interval
			delay(((due - now) / 1_000).toLong())
		}
	}
}
