// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import tv.nomercy.player.core.device.Part
import tv.nomercy.player.core.device.ReasonCode

// False on Android: the phone and TV engines keep their own waits.
internal expect val mpvWatchesSilentFiles: Boolean

/** Sees a file that neither opens nor ends: mpv reports nothing for it. */
internal class MpvLoadWatch(
	private val property: (String) -> String?,
	/** Null: this engine watches for no silent file. */
	private val silentPieceSeconds: () -> Int?,
) {
	private var waitsSince: Long? = null
	private var lookedAt: Long = 0L

	@Volatile var isWaiting: Boolean = false
		private set

	@Synchronized
	fun newSource(nowMs: Long) {
		waitsSince = nowMs.takeIf { silentPieceSeconds() != null }
		lookedAt = nowMs
		isWaiting = false
	}

	/** The file was stopped or ended: nothing is waited for any more. */
	@Synchronized
	fun settle() {
		waitsSince = null
		isWaiting = false
	}

	/** The failure, once per file, when it did not open in time. */
	@Synchronized
	fun failure(
		nowMs: Long,
		pollMs: Long,
	): EngineFailure? {
		val elapsed = elapsedWhileOpening(nowMs) ?: return null
		val limit = silentPieceSeconds() ?: return null
		isWaiting = elapsed >= pollMs
		// This is the last chance to stop before the next tick would exceed the budget.
		val overdue = elapsed + pollMs >= limit * MILLIS_PER_SECOND
		return if (overdue) {
			waitsSince = null
			EngineFailure(STALLED, 0, ReasonCode.NETWORK_UNREACHABLE).also { it.part = Part.LINE }
		} else {
			null
		}
	}

	private fun elapsedWhileOpening(nowMs: Long): Long? {
		if (waitsSince == null) return null
		if (nowMs - lookedAt > SLEEP_GAP_MS) newSource(nowMs)
		lookedAt = nowMs
		if ((property("track-list/count")?.toIntOrNull() ?: 0) > 0) settle()
		return waitsSince?.let { nowMs - it }
	}
}

// The web player's code for a piece that never answers.
private const val STALLED: String = "core:network/stalled"

private const val MILLIS_PER_SECOND: Long = 1_000L

// A look this late means the machine slept or stood still, which is no wait for a file.
private const val SLEEP_GAP_MS: Long = 2_000L
