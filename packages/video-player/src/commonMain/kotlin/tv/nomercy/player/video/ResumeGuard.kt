// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video

import tv.nomercy.player.video.item.VideoPlaylistItem

// Whether a saved position is close enough to the end to treat as finished.
//
// Ported from the deprecated app's `VideoPlayer.resumeGuardMs` (R6: "the
// shipped Android app is a source, not a cross-check" — this row is explicitly
// "Must build", not an app-only invention). Absent from the web trio because
// the web player never had a start-kill loop to guard against: a server-saved
// progress at or near the end sent straight back into `load(startPositionMs)`
// hits end-of-stream immediately, and every subsequent play attempt repeats
// it. Guarding at load time, once, is cheaper than teaching every consumer of
// `ended` to tell "just finished" from "chose to restart" apart.
public object ResumeGuard {
	// Within this many seconds of the end, treat as fully watched.
	public const val TRAILING_SECONDS: Long = 30L

	// At or above this percentage, treat as fully watched.
	public const val PERCENT_THRESHOLD: Float = 95f

	// A fraction expressed out of one hundred, matching the server's field.
	private const val PERCENT_SCALE: Float = 100f

	private const val MILLIS_PER_SECOND: Long = 1000L
	private const val MAX_SEEK_SECONDS: Long = 9_007_199_254_740_991L

	// The `startPositionMs` [tv.nomercy.player.core.ports.LoadOptions] should
	// actually carry — `savedSeconds` unchanged (as milliseconds) short of the
	// finished thresholds, `0` once either one is crossed. Both durations are
	// seconds, matching the server's own contract; the return value is
	// milliseconds, matching the engine's.
	public fun startPositionMs(
		savedSeconds: Long,
		durationSeconds: Long,
		percentComplete: Float = (savedSeconds.toFloat() / durationSeconds.toFloat()) * PERCENT_SCALE,
	): Long {
		if (savedSeconds !in 1L..MAX_SEEK_SECONDS || durationSeconds <= 0L) return 0L
		val nearEnd: Boolean = savedSeconds >= durationSeconds - TRAILING_SECONDS
		val highPercent: Boolean = percentComplete >= PERCENT_THRESHOLD
		return if (nearEnd || highPercent) 0L else savedSeconds * MILLIS_PER_SECOND
	}

	/**
	 * The same answer for an item that carries its own progress and runtime.
	 *
	 * Here rather than at each call site because more than one thing needs it
	 * and they have to agree: the player starts the engine here, and a consumer
	 * resolving a server-side transcode has to ask the encoder to begin at the
	 * very same second. Two copies of this rule would disagree the first time
	 * one of them was tuned.
	 */
	public fun startPositionMs(item: VideoPlaylistItem): Long {
		val saved: Double = item.progress?.time ?: 0.0
		val duration: Double = item.durationSeconds ?: 0.0
		if (saved <= 0.0 || duration <= 0.0) return 0L

		return startPositionMs(saved.toLong(), duration.toLong())
	}
}
