// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video

import tv.nomercy.player.core.media.sameLanguageTag
import tv.nomercy.player.core.ports.SubtitleTrack
import tv.nomercy.player.core.ports.subtitleKindOf

/** What the viewer asked for. A null [track] asks for no subtitle. */
internal data class SubtitleAsk(
	val track: SubtitleTrack?,
)

/** The track of [tracks] with the language and kind of [chosen]. Null: the language is not there. */
internal fun sameSubtitleIn(
	tracks: List<SubtitleTrack>,
	chosen: SubtitleTrack,
): SubtitleTrack? {
	val language: List<SubtitleTrack> = tracks.filter { sameLanguageTag(it.language, chosen.language) }
	val kind: List<SubtitleTrack> = language.filter { subtitleKindOf(it.label) == subtitleKindOf(chosen.label) }

	return kind.firstOrNull { it.format == chosen.format }
		?: kind.firstOrNull()
		?: language.firstOrNull()?.let { tracks[preferFullVariant(tracks, tracks.indexOf(it))] }
}
