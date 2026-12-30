// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.item

import tv.nomercy.player.core.media.Chapter
import tv.nomercy.player.core.ports.SubtitleTrack

/** The files that sit beside one file of a film. What is left out is gone. */
public data class SidecarTracksInput(
	val subtitles: List<SubtitleTrack> = emptyList(),
	val chapters: List<Chapter> = emptyList(),
	/** Read only when [chapters] is empty. */
	val chapterFile: String? = null,
	val previewSpriteUrl: String? = null,
	val fontUrls: List<String> = emptyList(),
	val fontManifestUrl: String? = null,
)

/** [base] with the files of another file of the same film. */
internal class SidecarTrackedItem(
	base: VideoPlaylistItem,
	tracks: SidecarTracksInput,
) : VideoPlaylistItem by base {
	// Delegating this call would discard the replacement files and return the original item.
	override fun snapshot(): VideoPlaylistItem = this

	override val subtitles: List<SubtitleTrack> = tracks.subtitles
	override val chapters: List<Chapter> = tracks.chapters
	override val chapterFile: String? = tracks.chapterFile
	override val previewSpriteUrl: String? = tracks.previewSpriteUrl
	override val fontUrls: List<String> = tracks.fontUrls
	override val fontManifestUrl: String? = tracks.fontManifestUrl
}
