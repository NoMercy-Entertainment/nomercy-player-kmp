// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.plugins.cast

import tv.nomercy.player.core.ports.SUBTITLE_KIND_DESCRIPTIONS
import tv.nomercy.player.core.ports.SubtitleTrack

// A Cast receiver draws VTT as a text track. Other kinds go in `customData`, for a receiver that draws them.

internal const val VTT: String = "vtt"
private const val VTT_TYPE: String = "text/vtt"
internal const val TRACKS: String = "tracks"
internal const val ACTIVE_TRACK_IDS: String = "activeTrackIds"

private val OTHER_FORMATS: Set<String> = setOf("ass", "ssa", "srt", "sup", "sub")

/** The format a subtitle address names; an address that names none is VTT. */
internal fun subtitleFormat(url: String): String {
	val end: String =
		url
			.substringBefore('?')
			.substringBefore('#')
			.substringAfterLast('.')
			.lowercase()
	return if (end in OTHER_FORMATS) end else VTT
}

/** The load's `tracks`, `activeTrackIds` and `customData.subtitles` for the item's subtitle files. */
internal suspend fun CastMediaInfo.withSubtitles(
	subtitles: List<SubtitleTrack>,
	chosen: SubtitleTrack?,
	address: suspend (String) -> String,
): CastMediaInfo {
	val files: List<Sidecar> =
		subtitles
			.filter { it.url != null && it.kind != SUBTITLE_KIND_DESCRIPTIONS }
			.mapIndexed { index, file -> Sidecar(index + 1L, file, address(file.url.orEmpty())) }
	if (files.isEmpty()) return this

	val (text, others) = files.partition { it.format == VTT }
	val added: Map<String, Any?> =
		buildMap {
			if (text.isNotEmpty()) put(TRACKS, text.map { it.toTrack() })
			text.chosen(chosen)?.let { put(ACTIVE_TRACK_IDS, listOf(it)) }
			if (others.isNotEmpty()) put(CUSTOM_DATA, customDataWith(others, others.chosen(chosen)))
		}
	return copy(extras = extras + added)
}

private class Sidecar(
	val id: Long,
	val file: SubtitleTrack,
	val address: String,
) {
	val format: String = subtitleFormat(file.url.orEmpty())

	fun toTrack(): CastTrack =
		CastTrack(
			id,
			CastTrackType.TEXT,
			file.language.ifBlank { null },
			file.label,
			url = address,
			contentType = VTT_TYPE,
		)

	fun toData(): Map<String, Any?> =
		buildMap {
			put("id", id)
			file.language.ifBlank { null }?.let { put("language", it) }
			put("name", file.label)
			put("url", address)
			put("format", format)
		}
}

private fun List<Sidecar>.chosen(track: SubtitleTrack?): Long? = firstOrNull { it.file.url == track?.url }?.id

private fun CastMediaInfo.customDataWith(
	others: List<Sidecar>,
	active: Long?,
): Map<Any?, Any?> =
	buildMap {
		(extras[CUSTOM_DATA] as? Map<*, *>)?.let { putAll(it) }
		put("subtitles", others.map { it.toData() })
		active?.let { put("activeSubtitle", it) }
	}
