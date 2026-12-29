// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.media

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

// loadQueue's parser when the host passes none: a JSON array of objects with id, url and title.
// An entry without id or url fails the parse rather than joining the queue half made.
internal fun parsePlainPlaylist(raw: String): List<PlaylistItem> =
	Json.parseToJsonElement(raw).jsonArray.map { element ->
		val entry: JsonObject = element.jsonObject
		MediaItem(
			id = requireNotNull(entry.text("id")) { "A playlist entry has no id." },
			url = requireNotNull(entry.text("url")) { "A playlist entry has no url." },
			title = entry.text("title"),
		)
	}

private fun JsonObject.text(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull
