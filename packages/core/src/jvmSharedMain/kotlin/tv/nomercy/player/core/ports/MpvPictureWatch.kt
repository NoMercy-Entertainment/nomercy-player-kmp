// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

// Null where the engine draws by itself: Android keeps mpv's own surface.
internal expect val mpvPictureWaitMs: Long?

/** Sees a file with a video track that plays and draws nothing: mpv itself reports no error for it. */
internal class MpvPictureWatch(
	private val property: (String) -> String?,
	private val waitMs: Long?,
) {
	private var waitsSince: Long? = null
	private var lookedAt: Long = 0L

	/** A picture of this file reached the screen. */
	@Volatile
	var hasDrawn: Boolean = false
		private set
	private var isReported: Boolean = false

	@Synchronized
	fun newSource() {
		waitsSince = null
		hasDrawn = false
		isReported = false
	}

	@Synchronized
	fun drawn(nowMs: Long) {
		hasDrawn = true
		waitsSince = nowMs
	}

	/** True once per file, when its picture did not come. */
	@Synchronized
	fun isMissing(nowMs: Long): Boolean {
		val limit: Long = waitMs ?: return false
		val hasSlept: Boolean = nowMs - lookedAt > SLEEP_GAP_MS
		lookedAt = nowMs
		if (isReported || !hasPictureTrack()) return false
		isReported = hasEndedUnseen() || hasWaited(nowMs, limit, hasSlept)
		return isReported
	}

	// mpv stands paused on the last frame, so the wait below would never run out.
	private fun hasEndedUnseen(): Boolean = !hasDrawn && property("eof-reached") == YES

	private fun hasWaited(
		nowMs: Long,
		limit: Long,
		hasSlept: Boolean,
	): Boolean {
		if (hasSlept || STANDING.any { property(it) == YES }) waitsSince = null
		val since: Long = waitsSince ?: nowMs.also { waitsSince = it }
		return nowMs - since >= limit
	}

	// Not only the selected track: mpv deselects a video track it cannot decode and plays the sound on.
	private fun hasPictureTrack(): Boolean {
		val count: Int = property("track-list/count")?.toIntOrNull() ?: return false
		return (0 until count).any { index ->
			property("track-list/$index/type") == "video" && property("track-list/$index/albumart") != YES
		}
	}
}

private val STANDING: List<String> = listOf("pause", "paused-for-cache", "seeking")

private const val YES: String = "yes"

// A look this late means the machine slept or stood still, which is no wait for a picture.
private const val SLEEP_GAP_MS: Long = 2_000L
