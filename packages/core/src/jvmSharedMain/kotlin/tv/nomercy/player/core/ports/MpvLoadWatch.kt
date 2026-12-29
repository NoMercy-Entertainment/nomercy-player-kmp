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
	private var isOpening: Boolean = false
	private var waitsSince: Long? = null
	private var lookedAt: Long = 0L

	@Synchronized
	fun newSource() {
		isOpening = true
		waitsSince = null
	}

	/** The file was stopped or ended: nothing is waited for any more. */
	@Synchronized
	fun settle() {
		isOpening = false
	}

	/** The failure, once per file, when it did not open in time. */
	@Synchronized
	fun failure(nowMs: Long): EngineFailure? {
		if (!isOverdue(nowMs)) return null
		isOpening = false
		return EngineFailure(STALLED, 0, ReasonCode.NETWORK_UNREACHABLE).also { it.part = Part.LINE }
	}

	private fun isOverdue(nowMs: Long): Boolean {
		val hasSlept: Boolean = nowMs - lookedAt > SLEEP_GAP_MS
		lookedAt = nowMs
		if (isOpening && (property("track-list/count")?.toIntOrNull() ?: 0) > 0) isOpening = false
		val limit: Int = silentPieceSeconds()?.takeIf { isOpening } ?: return false
		val since: Long = waitsSince?.takeUnless { hasSlept } ?: nowMs.also { waitsSince = it }
		return nowMs - since >= limit * MILLIS_PER_SECOND
	}
}

// The web player's code for a piece that never answers.
private const val STALLED: String = "core:network/stalled"

private const val MILLIS_PER_SECOND: Long = 1_000L

// A look this late means the machine slept or stood still, which is no wait for a file.
private const val SLEEP_GAP_MS: Long = 2_000L
