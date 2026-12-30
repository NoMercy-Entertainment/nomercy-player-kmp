// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.cast.receiver

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import tv.nomercy.player.core.plugins.cast.CastTrack
import tv.nomercy.player.core.plugins.cast.CastTrackType
import tv.nomercy.player.core.plugins.cast.GoogleCastLoad
import tv.nomercy.player.core.ports.SubtitleTrack

// The sender's subtitle files: VTT in the load's tracks, other kinds in `customData.subtitles`.

internal class LoadSidecars(
	val subtitles: List<SubtitleTrack>,
	val chosen: SubtitleTrack?,
)

internal fun GoogleCastLoad.sidecars(): LoadSidecars {
	val data: JsonObject? = customData?.let { Json.parseToJsonElement(it) as? JsonObject }
	val text: List<Pair<Long, SubtitleTrack>> =
		tracks.filter { it.type == CastTrackType.TEXT }.mapNotNull { it.toSidecar() }
	val others: List<Pair<Long, SubtitleTrack>> =
		(data?.get("subtitles") as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.toSidecar() }

	// Ids are the sender's order of the files.
	val all: List<Pair<Long, SubtitleTrack>> = (text + others).sortedBy { it.first }
	val active: Long? = activeTrackIds.firstOrNull() ?: data?.text("activeSubtitle")?.toLongOrNull()
	return LoadSidecars(all.map { it.second }, all.firstOrNull { it.first == active }?.second)
}

private fun CastTrack.toSidecar(): Pair<Long, SubtitleTrack>? {
	val address: String = url ?: return null
	return id to subtitle(id, language, name, address)
}

private fun JsonObject.toSidecar(): Pair<Long, SubtitleTrack>? {
	val id: Long = text("id")?.toLongOrNull() ?: return null
	val url: String = text("url") ?: return null
	val track = subtitle(id, text("language"), text("name"), url)
	val format = text("format")?.takeIf { it.isNotBlank() }
	return id to (format?.let { track.copy(format = it) } ?: track)
}

private fun subtitle(
	id: Long,
	language: String?,
	name: String?,
	url: String,
): SubtitleTrack = SubtitleTrack("cast-$id", language.orEmpty(), name.orEmpty(), url = url)

private fun JsonObject.text(name: String): String? = (this[name] as? JsonPrimitive)?.content
