// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video

import tv.nomercy.player.core.events.ALIGN_CENTER
import tv.nomercy.player.core.events.FULL_SIZE
import tv.nomercy.player.core.events.SubtitleCue
import tv.nomercy.player.core.events.SubtitleCueChange

private val CAPTION_FORMATS: Set<String> = setOf("cea-608", "cea-708")

// CEA-608/708 gives one cue per screen row at its grid position; a viewer reads them as one block at the bottom.
internal fun SubtitleCueChange.asShown(format: String?): SubtitleCueChange =
	if (format in CAPTION_FORMATS && cues.isNotEmpty()) copy(cues = listOf(block(cues))) else this

private fun block(rows: List<SubtitleCue>): SubtitleCue {
	val ordered: List<SubtitleCue> = rows.sortedBy { it.line ?: 0.0 }

	return SubtitleCue(
		text = ordered.joinToString("\n") { it.text },
		plainText = ordered.joinToString("\n") { it.plainText },
		align = ALIGN_CENTER,
		size = FULL_SIZE,
	)
}
