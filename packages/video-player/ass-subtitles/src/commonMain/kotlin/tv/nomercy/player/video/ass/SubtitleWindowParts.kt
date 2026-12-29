// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ass

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import tv.nomercy.libass.TrackEvent

private const val CONTRACT = 1

/** The answer of `GET {windows}`. */
internal class HeaderPart(
	val version: String,
	val header: String,
	val fileBytes: Long,
)

/** The answer of `GET {windows}?from={ms}`. */
internal class TimeWindow(
	val version: String,
	val fromMs: Long,
	val toMs: Long,
	val more: Boolean,
	val events: List<TrackEvent>,
)

internal fun headerPart(text: String): HeaderPart {
	val part = contractObject(text)
	return HeaderPart(part.text("version"), part.text("header"), part.number("bytes"))
}

internal fun timeWindow(text: String): TimeWindow {
	val part = contractObject(text)
	return TimeWindow(
		version = part.text("version"),
		fromMs = part.number("from_ms"),
		toMs = part.number("to_ms"),
		more = part.getValue("more").jsonPrimitive.boolean,
		events = part.getValue("events").jsonArray.map { element -> trackEvent(element.jsonObject) },
	)
}

private fun contractObject(text: String): JsonObject {
	val part = Json.parseToJsonElement(text).jsonObject
	require(part.number("contract") == CONTRACT.toLong()) { "not a subtitle parts answer this player knows" }
	return part
}

private fun trackEvent(event: JsonObject): TrackEvent =
	TrackEvent(
		event.getValue("number").jsonPrimitive.int,
		event.number("start_ms"),
		event.number("duration_ms"),
		event.text("data"),
	)

private fun JsonObject.number(name: String): Long = getValue(name).jsonPrimitive.long

private fun JsonObject.text(name: String): String {
	val value = getValue(name).jsonPrimitive
	require(value.isString) { "$name is not text" }
	return value.content
}
