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
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.plugins.cast.CastConfig
import tv.nomercy.player.core.plugins.cast.CastCredentials
import tv.nomercy.player.core.plugins.cast.CastMediaInfo
import tv.nomercy.player.core.plugins.cast.CastMediaMetadata
import tv.nomercy.player.core.plugins.cast.CastReceiverSettings
import tv.nomercy.player.core.plugins.cast.CastTrack
import tv.nomercy.player.core.plugins.cast.CastTrackType
import tv.nomercy.player.core.plugins.cast.GoogleCastControl
import tv.nomercy.player.core.plugins.cast.GoogleCastLoad
import tv.nomercy.player.core.ports.AudioTrack
import tv.nomercy.player.core.ports.SubtitleTrack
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
	override val subtitles: List<SubtitleTrack> = emptyList(),
) : VideoPlaylistItem

private const val ENGLISH = "English"
private const val DUTCH = "Dutch"
private const val CONTENT_ID = "contentId"
private const val TRACK_ID = "trackId"
private const val LANGUAGE = "language"

private val subtitleFiles =
	listOf(
		SubtitleTrack("s-en", "en", ENGLISH, url = "https://example.test/subs/en.vtt"),
		SubtitleTrack("s-nl", "nl", DUTCH, url = "https://example.test/subs/nl.ass"),
	)

private const val SUBTITLED = "subtitled"
private const val TRACK_LIST = "tracks"
private const val QUEUED = "queued"
private const val QUEUE_DATA = "queueData"
private const val START_INDEX = "startIndex"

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

		assertEquals("a7008f09a8474849559eda72910a387fc619752ae4c34b80e71f731efda45f09", hash)
	}

	// cast-behavior 19, cast-behavior 18
	@Test
	fun theSenderShowsTheRecordedTelevisionPicks() =
		runTest {
			val casting = castingChoices()
			val volume: JsonObject = choices().part("volume")
			val heard: MutableList<Any> = mutableListOf()
			casting.hears(choices().part(STATUS))
			casting.player.on(CoreEvents.Volume) { heard += it.level }
			casting.player.on(CoreEvents.Mute) { heard += it.muted }

			casting.hears(choices().part("television"), volume)

			assertEquals("en", casting.player.subtitle()?.language)
			assertEquals("en", casting.player.audioTrack()?.language)
			assertEquals(1.25, casting.player.playbackRate())
			assertEquals(listOf<Any>(50, true), heard)
		}

	private suspend fun TestScope.castingChoices(): CastingChoices {
		val room = Room(this)
		val backend =
			FakeVideoBackend().apply {
				subtitleTracks = listOf(SubtitleTrack("s0", "en", ENGLISH), SubtitleTrack("s1", "nl", DUTCH))
				audio = listOf(AudioTrack("a0", "en", ENGLISH), AudioTrack("a1", "nl", DUTCH))
			}
		val player = NMVideoPlayer(backend, backend, scope = backgroundScope)
		player.setup()
		player.queue(listOf(RecordedEpisode()))
		player.addPlugin(CastSenderPlugin(player, backgroundScope, room.sender))
		runCurrent()
		room.cast.join()
		runCurrent()
		return CastingChoices(this, room, player)
	}

	// The recorded status and picks, with what this sender asked for in place of the recorded asks.
	private suspend fun TestScope.recordedChoices(): JsonObject {
		val casting = castingChoices()
		casting.hears(choices().part(STATUS))
		casting.player.subtitle(casting.player.subtitles()[1])
		runCurrent()
		casting.player.audioTrack(casting.player.audioTracks()[1])
		casting.player.playbackRate(1.5)
		runCurrent()

		val asked: List<GoogleCastControl> = casting.room.cast.controls
		val tracks = asked.filterIsInstance<GoogleCastControl.ActiveTracks>().last().trackIds
		val rate = asked.filterIsInstance<GoogleCastControl.PlaybackRate>().single().rate
		val editTracks = buildJsonObject { putJsonArray(ACTIVE_TRACKS) { tracks.forEach { add(it) } } }
		val speed = JsonObject(choices().part(SET_RATE) + (RATE_KEY to JsonPrimitive(rate)))

		return JsonObject(choices() + ("editTracks" to editTracks) + (SET_RATE to speed))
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

	// cast-behavior 19
	@Test
	fun theReceiverReadsTheRecordedSubtitleLoad() =
		runTest {
			val room = Room(this)
			room.cast.join()

			room.cast.tvEvents?.onLoad(recordedPart(SUBTITLED).toLoad()) {}
			runCurrent()

			val launch =
				room.playback.commands
					.filterIsInstance<ReceiverCommand.Launch>()
					.single()
			assertEquals(subtitleFiles.map { it.url }, launch.subtitles.map { it.url })
			assertEquals(subtitleFiles.first().url, launch.subtitle?.url)
		}

	// cast-behavior 20
	@Test
	fun theReceiverReadsTheRecordedQueueLoad() =
		runTest {
			val room = Room(this)
			room.cast.join()

			room.cast.tvEvents?.onLoad(recordedPart(QUEUED).toLoad()) {}
			runCurrent()

			val launch =
				room.playback.commands
					.filterIsInstance<ReceiverCommand.Launch>()
					.single()
			assertEquals(listOf("An episode", "The next episode"), launch.queue.map { it.title })
			assertEquals(0, launch.queueIndex)
		}

	// cast-behavior 46: an older receiver reads the fields it knows, so tracks only add to the load.
	@Test
	fun theSubtitleLoadOnlyAddsToTheOlderLoad() {
		val older: JsonObject = recordedPart(EPISODE).part(MEDIA_KEY)
		val newer: JsonObject = recordedPart(SUBTITLED).part(MEDIA_KEY)

		assertEquals(older.keys, newer.keys - TRACK_LIST - CUSTOM_DATA)
		assertEquals(older.getValue(CONTENT_ID), newer.getValue(CONTENT_ID))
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

	private fun kotlinx.serialization.json.JsonArrayBuilder.addExchange(room: Room) {
		val load: GoogleCastLoad = room.cast.loads.single()
		val answer: String =
			room.cast.senderSent
				.single()
				.second
		addMessage(SENDER, "load", load.toJson())
		addMessage(RECEIVER, MESSAGE, parse(room.cast.tvSent.first()))
		addMessage(SENDER, MESSAGE, parse(answer))
		addMessage(RECEIVER, MESSAGE, parse(room.cast.tvSent.last()))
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
		val subtitledLoad: GoogleCastLoad = loadOfTheEpisode(subtitleFiles)
		val picks: JsonObject = recordedChoices()

		val file: JsonObject =
			buildJsonObject {
				put("contractVersion", "2.0.4")
				putJsonArray("messages") { addExchange(room) }
				putJsonObject(EPISODE) {
					put(MEDIA_KEY, episodeLoad.toJson().getValue(MEDIA_KEY))
				}
				put(SUBTITLED, subtitledLoad.toJson())
				// No sender of this library writes a queue; Google's senders and other apps do.
				val next = episodeLoad.copy(contentId = "https://example.test/next.m3u8", title = "The next episode")
				put(QUEUED, episodeLoad.copy(queue = listOf(episodeLoad, next)).toJson())
				put("choices", picks)
			}
		return format.encodeToString(JsonObject.serializer(), file) + "\n"
	}

	// The load a video player makes of an episode, not one written by hand.
	private suspend fun TestScope.loadOfTheEpisode(files: List<SubtitleTrack> = emptyList()): GoogleCastLoad {
		val room = Room(this)
		val backend = FakeVideoBackend()
		val player = NMVideoPlayer(backend, backend, scope = backgroundScope)
		val item = RecordedEpisode(subtitles = files)
		player.setup()
		player.queue(listOf(item))
		if (files.isNotEmpty()) {
			player.load(item)
			runCurrent()
			player.subtitle(player.subtitles().first())
		}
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

private const val STATUS = "status"
private const val ACTIVE_TRACKS = "activeTrackIds"
private const val CURRENT_TIME = "currentTime"
private const val AUTOPLAY = "autoplay"
private const val SET_RATE = "setPlaybackRate"
private const val RATE_KEY = "playbackRate"

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
private class CastingChoices(
	val scope: TestScope,
	val room: Room,
	val player: NMVideoPlayer,
) {
	// The media status and receiver volume of the recorded file, as the Cast SDK hands them over.
	fun hears(
		status: JsonObject,
		volume: JsonObject? = null,
	) {
		val tracks =
			((choices().part(STATUS)[MEDIA_KEY] as? JsonObject)?.get("tracks") as? JsonArray).orEmpty().map {
				val track = it.jsonObject
				CastTrack(
					track.getValue(TRACK_ID).jsonPrimitive.long,
					CastTrackType.valueOf(track.string("type").orEmpty()),
					track.string(LANGUAGE),
					track.string("name"),
				)
			}
		room.cast.senderEvents?.onSettings(
			CastReceiverSettings(
				volume = volume?.getValue("level")?.jsonPrimitive?.double,
				muted = volume?.getValue("muted")?.jsonPrimitive?.boolean,
				playbackRate = status.getValue(RATE_KEY).jsonPrimitive.double,
				tracks = tracks,
				activeTrackIds = status.getValue(ACTIVE_TRACKS).jsonArray.map { it.jsonPrimitive.long },
			),
		)
		scope.runCurrent()
	}
}

private fun choices(): JsonObject =
	format
		.parseToJsonElement(recording.readText())
		.jsonObject
		.getValue("choices")
		.jsonObject

private fun JsonObject.part(name: String): JsonObject = getValue(name).jsonObject

private fun recordedPart(name: String): JsonObject =
	format
		.parseToJsonElement(recording.readText())
		.jsonObject
		.part(name)

// The load in the field names of Google's LoadRequestData, which the web library sends.
private fun GoogleCastLoad.toJson(): JsonObject =
	buildJsonObject {
		putJsonObject(MEDIA_KEY) {
			put(CONTENT_ID, contentId)
			put("contentType", contentType)
			put("streamType", streamType.name)
			put("metadata", metadataJson())
			customData?.let { put(CUSTOM_DATA, format.parseToJsonElement(it)) }
			if (tracks.isNotEmpty()) put(TRACK_LIST, tracksJson())
		}
		put(CURRENT_TIME, positionSeconds)
		put(AUTOPLAY, autoplay)
		if (activeTrackIds.isNotEmpty()) putJsonArray(ACTIVE_TRACKS) { activeTrackIds.forEach { add(it) } }
		credentials?.let {
			put("credentials", it.credentials)
			it.credentialsType?.let { type -> put("credentialsType", type) }
		}
		if (queue.isNotEmpty()) put(QUEUE_DATA, queueJson())
	}

private fun GoogleCastLoad.queueJson(): JsonObject =
	buildJsonObject {
		putJsonArray("items") {
			queue.forEach { item -> addJsonObject { put(MEDIA_KEY, item.toJson().getValue(MEDIA_KEY)) } }
		}
		put(START_INDEX, queueIndex)
	}

private fun JsonObject.toQueue(): List<GoogleCastLoad> =
	((this[QUEUE_DATA] as? JsonObject)?.get("items") as? JsonArray).orEmpty().map {
		val unset = mapOf(CURRENT_TIME to JsonPrimitive(0), AUTOPLAY to JsonPrimitive(true))
		JsonObject(it.jsonObject + unset).toLoad()
	}

private fun GoogleCastLoad.tracksJson(): JsonArray =
	buildJsonArray {
		tracks.forEach { track ->
			addJsonObject {
				put(TRACK_ID, track.id)
				put("type", track.type.name)
				put("subtype", "SUBTITLES")
				put("trackContentId", track.url)
				put("trackContentType", track.contentType)
				put(LANGUAGE, track.language)
				put("name", track.name)
			}
		}
	}

private fun JsonObject.toTracks(): List<CastTrack> =
	(this[TRACK_LIST] as? JsonArray).orEmpty().map {
		val track = it.jsonObject
		CastTrack(
			track.getValue(TRACK_ID).jsonPrimitive.long,
			CastTrackType.valueOf(track.string("type").orEmpty()),
			track.string(LANGUAGE),
			track.string("name"),
			url = track.string("trackContentId"),
			contentType = track.string("trackContentType"),
		)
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
		contentId = media.string(CONTENT_ID).orEmpty(),
		contentType = media.string("contentType").orEmpty(),
		positionSeconds = getValue(CURRENT_TIME).jsonPrimitive.double,
		autoplay = getValue(AUTOPLAY).jsonPrimitive.boolean,
		tracks = media.toTracks(),
		activeTrackIds = (this[ACTIVE_TRACKS] as? JsonArray).orEmpty().map { it.jsonPrimitive.long },
		title = metadata.string("title"),
		subtitle = metadata.string(SUBTITLE),
		images = (metadata[IMAGES] as? JsonArray).orEmpty().mapNotNull { it.jsonObject.string("url") },
		customData = media[CUSTOM_DATA]?.toString(),
		credentials = string("credentials")?.let { CastCredentials(it, string("credentialsType")) },
		seriesTitle = metadata.string(SERIES_TITLE),
		season = metadata.string(SEASON)?.toInt(),
		episode = metadata.string(EPISODE)?.toInt(),
		queue = toQueue(),
		queueIndex = (this[QUEUE_DATA] as? JsonObject)?.string(START_INDEX)?.toInt() ?: 0,
	)
}

private fun JsonObject.string(name: String): String? = (this[name] as? JsonPrimitive)?.content
