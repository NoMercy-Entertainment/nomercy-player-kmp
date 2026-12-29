// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.tv

import tv.nomercy.player.core.media.ChapterTrack

/*
 * Where the chapter buttons go, exactly as the web decides it.
 *
 * From `desktop-ui/helpers/chapters.ts`. Written out because the first native
 * version got both rules wrong in ways that only show up under a finger:
 *
 * - Back works the way a CD player works. Past the restart window it restarts
 *   the chapter; within it, it goes to the previous one. So pressing back twice
 *   in quick succession moves back a chapter.
 * - Forward **does nothing** past the last boundary. The obvious alternative,
 *   seeking to the end, turns a dead button into one that ends the episode.
 */

/**
 * Where back goes: the start of the current chapter when more than
 * [ChapterTrack.DEFAULT_RESTART_WINDOW] into it, the previous chapter's start up
 * to there, and **null** when there is no boundary behind this position at all.
 *
 * Null rather than 0, which is what it used to answer. A back button with a
 * target is a back button that is never disabled, and the web disables it —
 * walked backwards through Sintel in a browser it stays live at 745, 621, 557,
 * 445, 338, 207 and 107 and goes `aria-disabled="true"` at 0, and an item with
 * no chapters at all has both directions disabled from the first frame.
 */
public fun previousChapterStart(
	starts: List<Double>,
	timeSeconds: Double,
): Double? = starts.sorted().lastOrNull { it < timeSeconds - ChapterTrack.DEFAULT_RESTART_WINDOW }

/**
 * The chapter to jump forward to, or null when the position is past the last
 * boundary — which is a no-op rather than a seek to the end.
 */
public fun nextChapterStart(
	starts: List<Double>,
	timeSeconds: Double,
): Double? = starts.sorted().firstOrNull { it > timeSeconds + CHAPTER_GRACE_SECONDS }

/**
 * How far ahead a boundary must be for forward to jump to it, as on web: a
 * press landing on a boundary moves. Back has the restart window.
 */
public const val CHAPTER_GRACE_SECONDS: Double = 1.0
