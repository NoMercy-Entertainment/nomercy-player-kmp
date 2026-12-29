// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.errors

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import tv.nomercy.player.core.events.BackendErrorPayload
import java.io.File
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals

private class NamesWhatItWasTold(
	private val told: String,
) : Exception("the request failed") {
	override fun toString(): String = "failed for $told"
}

/** The cases web and native share, in every place the file names. */
class SharedRedactionCasesTest {
	private val source = File("scenarios/redaction-cases.json")

	private val file: JsonObject = Json.parseToJsonElement(source.readText()).jsonObject

	private val token: String = checkNotNull(file["token"]).jsonPrimitive.content

	private val places: Map<String, (String) -> Any?> =
		mapOf(
			"message" to { text -> error(message = text) },
			"suggestion" to { text -> error(suggestion = text) },
			"cause" to { text -> error(cause = IllegalStateException(text)) },
			"nested cause" to { text -> cleanedEvent(Exception("outer", Exception(text))) },
			"suppressed" to { text -> cleanedEvent(Exception("outer").apply { addSuppressed(Exception(text)) }) },
			"toString" to { text -> error(cause = NamesWhatItWasTold(text)) },
			"context text" to { text -> error(context = mapOf("said" to text)) },
			"context header map" to { text ->
				error(
					context =
						mapOf(
							"headers" to mapOf("Cookie" to text, "Set-Cookie" to listOf(text), "authorization" to text),
							"sent" to mapOf("X-Api-Key" to token),
						),
				)
			},
			"context error" to { text -> error(context = mapOf("failure" to Exception(text))) },
			"backend error event" to { text -> cleanedEvent(BackendErrorPayload(Exception(text), "network")) },
			"engine request fields" to { text ->
				val response =
					mapOf(
						"url" to "https://example.com/a.m3u8?token=$token",
						"headers" to mapOf("cookie" to text),
						"text" to text,
					)
				error(context = mapOf("response" to response))
			},
			"log line" to { text -> redacted(text) },
		)

	@Test
	fun theCasesAreTheOnesThatWereLocked() {
		val hash: String =
			MessageDigest.getInstance("SHA-256").digest(source.readBytes()).joinToString("") { "%02x".format(it) }

		assertEquals(File("redaction-cases.lock").readText().trim(), hash)
	}

	@Test
	fun everyPlaceTheFileNamesCanBeFilled() {
		val named: List<String> = checkNotNull(file["places"]).jsonArray.map { it.jsonPrimitive.content }

		assertEquals(named, places.keys.toList())
	}

	@Test
	fun noCaseShowsTheTokenInAnyPlace() {
		val shown: List<String> =
			cases().flatMap { case ->
				places.filter { (_, fill) -> token in everything(fill(case.text)) }.map { "${case.name} in ${it.key}" }
			}

		assertEquals(emptyList(), shown)
	}

	@Test
	fun whatIsNoSecretStays() {
		val lost: List<String> =
			cases().flatMap { case ->
				val told: String = error(message = case.text).message.orEmpty()
				case.kept.filterNot { it in told }.map { "${case.name}: $it" }
			}

		assertEquals(emptyList(), lost)
	}

	@Test
	fun aCleanedErrorKeepsItsTypeCodeAndContext() {
		val signed = "https://example.com/a.m3u8?token=$token"
		val whole: PlayerError = StateError("core:state/refused", message = signed, context = mapOf("part" to "server"))
		val beside: PlayerError = error(message = signed).apply { addSuppressed(Exception("Cookie: s=$token")) }

		val told: Any? = cleanedEvent(whole)
		val copied: Any? = cleanedEvent(beside)

		assertEquals(StateError::class, told!!::class)
		assertEquals("core:state/refused", (told as PlayerError).code)
		assertEquals("server", told.context["part"])
		assertEquals("core:network/failed", (copied as? PlayerError)?.code)
		assertEquals(false, token in everything(copied))
	}

	private class Case(
		val name: String,
		val text: String,
		val kept: List<String>,
	)

	private fun cases(): List<Case> =
		checkNotNull(file["cases"]).jsonArray.map { element ->
			val case: JsonObject = element.jsonObject
			Case(
				checkNotNull(case["name"]).jsonPrimitive.content,
				checkNotNull(case["text"]).jsonPrimitive.content,
				checkNotNull(case["kept"]).jsonArray.map { it.jsonPrimitive.content },
			)
		}

	private fun error(
		message: String? = null,
		suggestion: String? = null,
		cause: Throwable? = null,
		context: Map<String, Any?> = emptyMap(),
	): PlayerError =
		PlayerError(
			code = "core:network/failed",
			scope = ErrorScope.core(),
			message = message,
			cause = cause,
			context = context,
			suggestion = suggestion,
		)

	/** Everything a logger or a crash reporter reads from a value. */
	private fun everything(value: Any?): String =
		when (value) {
			is PlayerError ->
				listOf(value.stackTraceToString(), value.suggestion.orEmpty(), everything(value.context))
					.joinToString("\n")
			is Throwable -> value.stackTraceToString() + value.toString()
			is BackendErrorPayload -> everything(value.error)
			is Map<*, *> -> value.entries.joinToString { "${it.key}=${everything(it.value)}" }
			is List<*> -> value.joinToString { everything(it) }
			else -> value.toString()
		}
}
