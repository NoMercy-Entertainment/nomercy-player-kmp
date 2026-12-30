// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.scenarios

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

private const val ITEMS_FILE = "items.json"

/** One scenario as the shared files hold it. */
internal class Scenario(
	source: JsonObject,
) {
	val id: String = source.text("id").orEmpty()
	val players: List<String> = source.strings("players")
	private val needs: List<String> = source.strings("needs")
	val queue: List<String> = source.strings("queue")
	val steps: List<JsonObject> = source.getValue("steps").jsonArray.map { it.jsonObject }
	private val then: JsonObject = source.getValue("then").jsonObject

	val events: List<JsonObject> = then.getValue("events").jsonArray.map { it.jsonObject }
	val never: List<String> = then.strings("never")
	val state: JsonObject = then.getValue("state").jsonObject
	val error: JsonObject? = then["error"]?.jsonObject
	val warning: JsonObject? = then["warning"]?.jsonObject
	val opened: List<String>? = then["opened"]?.let { then.strings("opened") }
	private val setup: JsonObject? = source["setup"] as? JsonObject
	val isSignedIn: Boolean = setup?.text("signedIn") == "true"
	val seekStep: Double? = setup?.number(SEEK_STEP)

	/** Each request as its address and whether the sign-in went along. */
	val asked: List<Pair<String, Boolean>>? =
		then["asked"]?.jsonArray?.map { it.jsonObject }?.map {
			it.text("address").orEmpty() to (it.text("signedIn") == "true")
		}

	fun runsWith(abilities: Set<String>): Boolean = abilities.containsAll(needs)
}

/** The runner decides when the scripted engine fails; it has no picture and no requests of its own. */
internal val SCRIPTED_ENGINE: Set<String> = setOf("scripted_engine")

internal fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.content

internal fun JsonObject.number(key: String): Double? = text(key)?.toDoubleOrNull()

internal fun JsonObject.strings(key: String): List<String> =
	this[key]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()

private fun parse(text: String): JsonElement = Json.parseToJsonElement(text)

internal fun scenariosFor(player: String): List<Scenario> =
	SCENARIO_SOURCES
		.filterKeys { it != ITEMS_FILE }
		.values
		.flatMap { parse(it).jsonObject.getValue("scenarios").jsonArray }
		.map { Scenario(it.jsonObject) }
		.filter { player in it.players }

/** How many scenarios the lock says this player has. */
internal fun lockedCount(player: String): Int? =
	parse(SCENARIO_LOCK)
		.jsonObject
		.getValue("players")
		.jsonObject
		.number(player)
		?.toInt()

private val SCENARIO_ITEMS: Map<String, JsonObject> =
	parse(SCENARIO_SOURCES.getValue(ITEMS_FILE))
		.jsonArray
		.map { it.jsonObject }
		.associateBy { it.text("id").orEmpty() }

internal fun scenarioItem(id: String): JsonObject = requireNotNull(SCENARIO_ITEMS[id]) { "items.json has no item $id" }

internal fun scenarioItemAt(url: String): JsonObject? = SCENARIO_ITEMS.values.firstOrNull { it.text("url") == url }

/** How the server answers one subtitle file, or null when it just sends it. */
internal fun servedOf(url: String): String? =
	SCENARIO_ITEMS.values
		.flatMap { (it["subtitles"] as? JsonArray).orEmpty() }
		.filterIsInstance<JsonObject>()
		.firstOrNull { it.text("url") == url }
		?.text("served")

/** A player's item that still knows the JSON it was made from. */
public interface ScenarioSource {
	public val source: JsonObject
}
