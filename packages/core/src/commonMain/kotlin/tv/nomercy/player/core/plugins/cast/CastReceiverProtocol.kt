// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.plugins.cast

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The custom message namespace of the library's cast receiver. The web's `CAST_RECEIVER_NAMESPACE`. */
public const val CAST_RECEIVER_NAMESPACE: String = "urn:x-cast:entertainment.nomercy.player"

/** Branding for the library receiver, sent in `customData.brand` on load. A plain CSS color in [accent]. */
public data class CastBrand(
    val name: String? = null,
    val logoUrl: String? = null,
    val accent: String? = null,
)

/** One timed entry the receiver applies on its media clock. [at] and [range] are media seconds. */
public data class CastFeedEntry(
    val at: Double? = null,
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val cover: String? = null,
    val backdrop: String? = null,
    val themeColor: String? = null,
    val range: CastFeedRange? = null,
    /** The small "up next" line. */
    val next: CastFeedNext? = null,
)

/** The media-second span an entry covers; the receiver draws its progress over it. */
public data class CastFeedRange(
    val start: Double,
    val end: Double,
)

/** The "up next" line of an entry. */
public data class CastFeedNext(
    val title: String? = null,
    val cover: String? = null,
)

// Wire names are the receiver's protocol (web cast-receiver protocol.ts); one receiver serves both.

internal fun screenMessage(on: Boolean): String =
    buildJsonObject {
        put("type", "screen")
        put("on", on)
    }.toString()

internal fun feedMessage(entries: List<CastFeedEntry>): String =
    buildJsonObject {
        put("type", "feed")
        put("entries", kotlinx.serialization.json.JsonArray(entries.map { it.toJson() }))
    }.toString()

internal fun liveMessage(entry: CastFeedEntry): String =
    buildJsonObject {
        put("type", "live")
        put("entry", entry.toJson())
    }.toString()

private fun CastFeedEntry.toJson(): JsonObject =
    buildJsonObject {
        at?.let { put("at", it) }
        val texts =
            mapOf(
                "title" to title,
                "artist" to artist,
                "album" to album,
                "cover" to cover,
                "backdrop" to backdrop,
                "themeColor" to themeColor,
            )
        texts.forEach { (key, value) -> value?.let { put(key, it) } }
        range?.let { put("range", it.toJson()) }
        next?.let { put("next", it.toJson()) }
    }

private fun CastFeedRange.toJson(): JsonObject =
    buildJsonObject {
        put("start", start)
        put("end", end)
    }

private fun CastFeedNext.toJson(): JsonObject =
    buildJsonObject {
        title?.let { put("title", it) }
        cover?.let { put("cover", it) }
    }

/** The `reason` of a receiver-to-sender error message, or null when [raw] is anything else. */
internal fun receiverErrorReason(raw: String): String? {
    val message =
        runCatching {
            tv.nomercy.player.core.ports.PlayerJson.instance
                .parseToJsonElement(raw)
        }.getOrNull() as? JsonObject ?: return null
    val type = (message["type"] as? JsonPrimitive)?.takeIf { it.isString }?.content
    val reason = (message["reason"] as? JsonPrimitive)?.takeIf { it.isString }?.content
    return if (type == "error") reason else null
}

/** The customData map the receiver reads: backdrop, themeColor and brand, or null when none is set. */
internal fun receiverCustomData(
    backdrop: String?,
    themeColor: String?,
    brand: CastBrand?,
    existing: Any? = null,
): Map<String, Any?>? {
    val data: MutableMap<String, Any?> = mutableMapOf()
    (existing as? Map<*, *>)?.forEach { (key, value) -> if (key is String) data[key] = value }
    brand?.toMap()?.let { data["brand"] = it }
    backdrop?.takeIf { it.isNotEmpty() }?.let { data["backdrop"] = it }
    themeColor?.takeIf { it.isNotEmpty() }?.let { data["themeColor"] = it }
    return data.takeIf { it.isNotEmpty() }
}

private fun CastBrand.toMap(): Map<String, String>? =
    buildMap {
        name?.let { put("name", it) }
        logoUrl?.let { put("logoUrl", it) }
        accent?.let { put("accent", it) }
    }.takeIf { it.isNotEmpty() }
