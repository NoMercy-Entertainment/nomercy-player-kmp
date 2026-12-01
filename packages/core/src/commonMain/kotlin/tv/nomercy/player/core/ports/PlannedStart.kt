// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.TimeSource

private const val MICROS_PER_SECOND = 1_000_000.0
private const val MILLIS_PER_SECOND = 1_000.0

// The engines' audio clock for a planned crossfade start: monotonic seconds since the engine was built.
// A dispose of the secondary wakes a waiting start, which then does not fade.
internal class PlannedStart {
    private val origin: TimeSource.Monotonic.ValueTimeMark = TimeSource.Monotonic.markNow()
    private var wake: CompletableDeferred<Unit>? = null

    fun now(): Double = origin.elapsedNow().inWholeMicroseconds / MICROS_PER_SECOND

    /** True when [atSeconds] was reached; false when a dispose woke the wait first. */
    suspend fun awaitStart(atSeconds: Double): Boolean {
        val gate: CompletableDeferred<Unit> = CompletableDeferred<Unit>().also { wake = it }
        val waitMs: Long = ((atSeconds - now()) * MILLIS_PER_SECOND).toLong()
        if (waitMs <= 0L) return true
        return withTimeoutOrNull(waitMs) { gate.await() } == null
    }

    fun cancel() {
        wake?.complete(Unit)
        wake = null
    }
}
