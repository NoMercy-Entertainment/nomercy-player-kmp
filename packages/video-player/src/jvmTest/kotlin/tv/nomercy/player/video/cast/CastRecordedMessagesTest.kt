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
import tv.nomercy.player.testing.FakeVideoBackend
import tv.nomercy.player.video.NMVideoPlayer
import tv.nomercy.player.video.cast.receiver.ReceiverCommand
import tv.nomercy.player.video.item.VideoPlaylistItem
import tv.nomercy.player.video.item.WatchProgress
import java.io.File
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals

// One file, the same bytes in the web library and in this one.
private val recording = File("../core/scenarios/cast-messages.json")

private data class RecordedEpisode(
	override val id: String = "2",
	override val url: String = "https://example.test/episode.m3u8",
	override val title: String? = "An episode",
	override val image: String? = "https://example.test/still.jpg",
	override val show: String? = "A series",
	override val season: Int? = 1,
	override val episode: Int? = 2,
	override val durationSeconds: Double? = null,
	override val progress: WatchProgress? = null,
) : VideoPlaylistItem

private val format =
	Json {
		prettyPrint = true
		prettyPrintIndent = "  "
	}

private const val SENDER = "sender"
private const val RECEIVER = "receiver"
private const val MESSAGE = "message"
private const val SUBTITLE = "subtitle"
private const val SERIES_TITLE = "seriesTitle"
private const val SEASON = "season"
private const val EPISODE = "episode"
private const val IMAGES = "images"
private const val CUSTOM_DATA = "customData"
private const val MEDIA_KEY = "media"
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

		assertEquals("0ae726850f6a84d0e2096fc6521613b88529f2f81f2173cc37453922bce3a06f", hash)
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
		val episodeLoad: GoogleCastLoad = loadOfTheEpisode()

		val file: JsonObject =
			buildJsonObject {
				put("contractVersion", "2.0.4")
				putJsonArray("messages") {
					addMessage(SENDER, "load", room.cast.loads.single().toJson())
					addMessage(RECEIVER, MESSAGE, parse(room.cast.tvSent.first()))
					addMessage(SENDER, MESSAGE, parse(room.cast.senderSent.single().second))
					addMessage(RECEIVER, MESSAGE, parse(room.cast.tvSent.last()))
				}
				putJsonObject(EPISODE) {
					put(MEDIA_KEY, episodeLoad.toJson().getValue(MEDIA_KEY))
				}
			}
		return format.encodeToString(JsonObject.serializer(), file) + "\n"
	}

	// The load a video player makes of an episode, not one written by hand.
	private suspend fun TestScope.loadOfTheEpisode(): GoogleCastLoad {
		val room = Room(this)
		val backend = FakeVideoBackend()
		val player = NMVideoPlayer(backend, backend, scope = backgroundScope)
		player.setup()
		player.queue(listOf(RecordedEpisode()))
		player.addPlugin(CastSenderPlugin(player, backgroundScope, room.sender))
		runCurrent()
		room.cast.join()
		runCurrent()
		return room.cast.loads.single()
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
		putJsonObject(MEDIA_KEY) {
			put("contentId", contentId)
			put("contentType", contentType)
			put("streamType", streamType.name)
			put("metadata", metadataJson())
			customData?.let { put(CUSTOM_DATA, format.parseToJsonElement(it)) }
		}
		put("currentTime", positionSeconds)
		put("autoplay", autoplay)
		credentials?.let {
			put("credentials", it.credentials)
			it.credentialsType?.let { type -> put("credentialsType", type) }
		}
	}

private fun GoogleCastLoad.metadataJson(): JsonObject =
	buildJsonObject {
		title?.let { put("title", it) }
		subtitle?.let { put(SUBTITLE, it) }
		seriesTitle?.let { put(SERIES_TITLE, it) }
		season?.let { put(SEASON, it) }
		episode?.let { put(EPISODE, it) }
		putJsonArray(IMAGES) {
			images.forEach { addJsonObject { put("url", it) } }
		}
	}

private fun JsonObject.toLoad(): GoogleCastLoad {
	val media: JsonObject = getValue(MEDIA_KEY).jsonObject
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
		seriesTitle = metadata.string(SERIES_TITLE),
		season = metadata.string(SEASON)?.toInt(),
		episode = metadata.string(EPISODE)?.toInt(),
	)
}

private fun JsonObject.string(name: String): String? = (this[name] as? JsonPrimitive)?.content
