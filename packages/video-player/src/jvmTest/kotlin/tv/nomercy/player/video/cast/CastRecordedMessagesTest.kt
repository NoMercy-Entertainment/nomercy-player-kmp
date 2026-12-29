// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

@file:OptIn(
	kotlinx.coroutines.ExperimentalCoroutinesApi::class,
	kotlinx.serialization.ExperimentalSerializationApi::class,
)

package tv.nomercy.player.video.cast

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import tv.nomercy.player.core.plugins.cast.CastConfig
import tv.nomercy.player.core.plugins.cast.CastCredentials
import tv.nomercy.player.core.plugins.cast.CastMediaInfo
import tv.nomercy.player.core.plugins.cast.CastMediaMetadata
import tv.nomercy.player.core.plugins.cast.GoogleCastLoad
import tv.nomercy.player.video.cast.receiver.ReceiverCommand
import java.io.File
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals

// One file, the same bytes in the web library and in this one.
private val recording = File("../core/scenarios/cast-messages.json")

private val format =
	Json {
		prettyPrint = true
		prettyPrintIndent = "  "
	}

private const val SENDER = "sender"
private const val RECEIVER = "receiver"
private const val MESSAGE = "message"
private const val SUBTITLE = "subtitle"
private const val IMAGES = "images"
private const val CUSTOM_DATA = "customData"
private const val SECOND_SIGN_IN = "second-sign-in"

private val movie =
	CastMediaInfo(
		contentId = "https://example.test/movie.m3u8",
		contentType = "application/x-mpegURL",
		metadata =
			CastMediaMetadata(
				title = "A movie",
				extras = mapOf(SUBTITLE to "2026", IMAGES to listOf(mapOf("url" to "https://example.test/poster.jpg"))),
			),
		extras = mapOf(CUSTOM_DATA to mapOf("themeColor" to "#112233")),
	)

/**
 * The messages of one cast, as this library's sender and receiver write them.
 *
 * The sender test makes the file from a real session and compares the bytes; the
 * receiver test plays the same file back into a real receiver.
 */
class CastRecordedMessagesTest {
	// The web library holds the same hash, so a change on one side shows on the other.
	@Test
	fun theFileIsTheOneTheWebLibraryHolds() {
		val bytes: ByteArray = recording.readText().replace("\r\n", "\n").encodeToByteArray()
		val hash: String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

		assertEquals("43d62c0e36d42cde0ac605fc649d25e55c27b8dbc7f086e06923a6e76af2add3", hash)
	}

	@Test
	fun theSenderWritesTheRecordedMessages() =
		runTest {
			val produced: String = record()

			File("build/cast-messages.json").apply { parentFile.mkdirs() }.writeText(produced)

			assertEquals(recording.readText(), produced)
		}

	// cast-behavior 41
	@Test
	fun theReceiverReadsTheRecordedMessages() =
		runTest {
			val signedIn: MutableList<CastCredentials> = mutableListOf()
			val room = Room(this, signIn = { credentials, _ -> signedIn.add(credentials) })
			room.cast.join()

			for (entry in recorded(SENDER)) {
				val data: JsonObject = entry.getValue("data").jsonObject
				if (entry.text("channel") == "load") {
					room.cast.tvEvents?.onLoad(data.toLoad()) {}
				} else {
					room.cast.tvEvents?.onMessage("sender-1", data.toString())
				}
				runCurrent()
			}

			assertEquals(
				listOf<ReceiverCommand>(
					ReceiverCommand.Launch(movie.contentId, autoplay = true, positionMs = 90_000, title = "A movie"),
				),
				room.playback.commands,
			)
			assertEquals(listOf("first-sign-in", SECOND_SIGN_IN), signedIn.map { it.credentials })
		}

	@Test
	fun theSenderReadsTheRecordedMessages() =
		runTest {
			val room = Room(this, config = CastConfig(credentials = { CastCredentials(SECOND_SIGN_IN) }))
			val heard: MutableList<String> = mutableListOf()
			room.sender.observeMessages(FakeGoogleCast.NAMESPACE) { heard += it }
			room.cast.join()

			for (entry in recorded(RECEIVER)) {
				room.cast.tv.send(null, entry.getValue("data").jsonObject.toString())
				runCurrent()
			}

			assertEquals(1, room.cast.senderSent.size)
			assertEquals(listOf("""{"type":"error","reason":"cannot-play","code":905}"""), heard)
		}

	private suspend fun TestScope.record(): String {
		var issued = 0
		val secrets = listOf("first-sign-in", SECOND_SIGN_IN)
		val room =
			Room(
				this,
				config = CastConfig(credentials = { CastCredentials(secrets[issued++], "bearer") }),
				signIn = { _, _ -> true },
			)
		room.cast.join()
		room.sender.load(movie, 90.0)
		room.receiver.requestCredentials()
		runCurrent()
		room.receiver.reportError("cannot-play", 905)

		val file: JsonObject =
			buildJsonObject {
				put("contractVersion", "2.0.4")
				putJsonArray("messages") {
					addMessage(SENDER, "load", room.cast.loads.single().toJson())
					addMessage(RECEIVER, MESSAGE, parse(room.cast.tvSent.first()))
					addMessage(SENDER, MESSAGE, parse(room.cast.senderSent.single().second))
					addMessage(RECEIVER, MESSAGE, parse(room.cast.tvSent.last()))
				}
			}
		return format.encodeToString(JsonObject.serializer(), file) + "\n"
	}

	private fun kotlinx.serialization.json.JsonArrayBuilder.addMessage(
		from: String,
		channel: String,
		data: JsonObject,
	) {
		addJsonObject {
			put("from", from)
			put("channel", channel)
			put("data", data)
		}
	}

	private fun parse(json: String): JsonObject = format.parseToJsonElement(json).jsonObject

	private fun recorded(from: String): List<JsonObject> =
		parse(recording.readText())
			.getValue("messages")
			.jsonArray
			.map { it.jsonObject }
			.filter { it.text("from") == from }

	private fun JsonObject.text(name: String): String = getValue(name).jsonPrimitive.content
}

// The load in the field names of Google's LoadRequestData, which the web library sends.
private fun GoogleCastLoad.toJson(): JsonObject =
	buildJsonObject {
		putJsonObject("media") {
			put("contentId", contentId)
			put("contentType", contentType)
			put("streamType", streamType.name)
			putJsonObject("metadata") {
				title?.let { put("title", it) }
				subtitle?.let { put(SUBTITLE, it) }
				putJsonArray(IMAGES) {
					images.forEach { addJsonObject { put("url", it) } }
				}
			}
			customData?.let { put(CUSTOM_DATA, format.parseToJsonElement(it)) }
		}
		put("currentTime", positionSeconds)
		put("autoplay", autoplay)
		credentials?.let {
			put("credentials", it.credentials)
			it.credentialsType?.let { type -> put("credentialsType", type) }
		}
	}

private fun JsonObject.toLoad(): GoogleCastLoad {
	val media: JsonObject = getValue("media").jsonObject
	val metadata: JsonObject = media.getValue("metadata").jsonObject

	return GoogleCastLoad(
		contentId = media.string("contentId").orEmpty(),
		contentType = media.string("contentType").orEmpty(),
		positionSeconds = getValue("currentTime").jsonPrimitive.double,
		autoplay = getValue("autoplay").jsonPrimitive.boolean,
		title = metadata.string("title"),
		subtitle = metadata.string(SUBTITLE),
		images = (metadata[IMAGES] as? JsonArray).orEmpty().mapNotNull { it.jsonObject.string("url") },
		customData = media[CUSTOM_DATA]?.toString(),
		credentials = string("credentials")?.let { CastCredentials(it, string("credentialsType")) },
	)
}

private fun JsonObject.string(name: String): String? = (this[name] as? JsonPrimitive)?.content
