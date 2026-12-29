// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import tv.nomercy.player.core.media.Chapter
import tv.nomercy.player.core.ports.SubtitleTrack
import tv.nomercy.player.scenarios.BUGS_OF_EVERY_PLAYER
import tv.nomercy.player.scenarios.SCRIPTED_ENGINE
import tv.nomercy.player.scenarios.ScenarioPlayer
import tv.nomercy.player.scenarios.ScenarioSource
import tv.nomercy.player.scenarios.ScriptedVideoBackend
import tv.nomercy.player.scenarios.checkScenarios
import tv.nomercy.player.scenarios.number
import tv.nomercy.player.scenarios.otherScreen
import tv.nomercy.player.scenarios.scenariosFor
import tv.nomercy.player.scenarios.text
import tv.nomercy.player.testing.FakeStorage
import tv.nomercy.player.video.item.VideoPlaylistItem
import tv.nomercy.player.video.item.WatchProgress
import kotlin.test.Test
import kotlin.test.assertEquals

private const val NOT_FAILED = """event {"name":"itemFailed"} did not come in order; "itemFailed" came with []"""
private const val NOT_WARNED = """event {"name":"warning"} did not come in order; "warning" came with []"""
private const val STILL_PLAYING = "playing should be false, is true"
private const val UNNAMED = "got [media/decode-fatal-all /"
private const val PLAYLIST = "https://media.example.com/stream/master.m3u8"
private const val OPENED_TWICE = "should have opened [$PLAYLIST], opened [$PLAYLIST, $PLAYLIST]"
private const val EMPTY = "error should be core:media/empty-playlist / source_corrupt / container, $UNNAMED"
private const val REFUSED =
	"error should be core:auth/forbidden / access_denied / server, $UNNAMED access_denied / server]"
private const val NOT_MISSED = "warning should be core:stream/media-absent / source_missing / server, got []"
private const val SOUND = "core:media/decode-fatal-all / measured_decode_error"
private const val WORDS_ASKED = "https://media.example.com/words.vtt signed in"

/** Known bugs of the video player. A fixed bug fails the test. */
private val KNOWN_BUGS: Map<String, List<String>> =
	BUGS_OF_EVERY_PLAYER + mapOf(
		// MediaList.kt:297 tells no "item" when the current item is picked again.
		"queue/chapters-told-again" to
			listOf("""event {"name":"item"} did not come in order; "item" came with []"""),
		// VideoSubsystems.kt:60 keeps the chapters of the item before when the next one has none.
		"queue/item-change-resets-place" to listOf("chapters should be 0, is 2"),
		// QueueController.kt:161, an item picked before ready is never loaded.
		"queue/starts-at-saved-place" to listOf("seconds should be 25, is 0"),
		// PlayerContext.kt:271, nothing keeps the sound language the viewer picked.
		"subtitles/sound-language-stays-on-next-title" to listOf("audio should be nl, is en"),
		// SidecarSubtitleCues.kt:85 fetches the file again when its track is picked again.
		"subtitles/words-fetched-once" to
			listOf("should have asked [$WORDS_ASKED], asked [$WORDS_ASKED, $WORDS_ASKED]"),
		// SidecarSubtitleCues.kt:207 hands the host's transport the address with its raw space.
		"subtitles/spaced-file-name-asked-encoded" to
			listOf(
				"should have asked [https://media.example.com/the%20words.vtt], " +
					"asked [https://media.example.com/the words.vtt]",
			),
		// SidecarSubtitleCues.kt:119 stops the track and announces no empty cue list.
		"subtitles/off-or-new-item-clears" to listOf("cues should be 0, is 1"),
		// NMVideoPlayer.kt:361 carries a pick only from the item just before.
		"subtitles/pick-survives-new-item" to listOf("subtitle should be Nederlands, is off"),
		// BackendBridge.kt:493, a fatal engine error sends no itemFailed and leaves the player playing.
		"container/empty-playlist EXO" to listOf(NOT_FAILED, STILL_PLAYING),
		// AppleFailures.kt:92, MpvVideoBackend.kt: no final mark, so the empty playlist is loaded again.
		"container/empty-playlist AVPLAYER" to
			listOf(NOT_FAILED, "$EMPTY unexplained_error / null]", STILL_PLAYING, OPENED_TWICE),
		"container/empty-playlist MPV" to
			listOf(NOT_FAILED, "$EMPTY source_corrupt / container]", STILL_PLAYING, OPENED_TWICE),
		// BackendBridge.kt:61, a refusal gets an unprefixed decode code instead of core:auth/forbidden.
		"server/viewer-refused EXO" to listOf(NOT_FAILED, REFUSED, STILL_PLAYING),
		"server/viewer-refused AVPLAYER" to listOf(NOT_FAILED, REFUSED, STILL_PLAYING, OPENED_TWICE),
		"server/viewer-refused MPV" to listOf(NOT_FAILED, REFUSED, STILL_PLAYING, OPENED_TWICE),
		// Only ExoPlayerVideoBackend.kt marks a lost piece; the Apple and mpv backends do not.
		"server/one-piece-missing AVPLAYER" to listOf(NOT_WARNED, NOT_MISSED),
		"server/one-piece-missing MPV" to listOf(NOT_WARNED, NOT_MISSED),
		"sound_decoder/broken-sound EXO" to listOf(NOT_FAILED),
		// AppleFailures.kt:76, a sound that cannot be decoded is blamed on the picture decoder.
		"sound_decoder/broken-sound AVPLAYER" to
			listOf(
				NOT_FAILED,
				"error should be $SOUND / sound_decoder, got [$SOUND / video_decoder, $SOUND / video_decoder]",
			),
		// SidecarSubtitleCues.kt: a file that parses to no cues is not reported.
		"subtitles/broken-file-is-told EXO" to
			listOf("event {\"name\":\"warning\"} did not come in order; \"warning\" came with []"),
		// MpvVideoBackend.kt:626, mpv names a black picture only, which ends the item with no skip.
		"video_decoder/damaged-place MPV" to
			listOf(
				NOT_WARNED,
				"\"error\" came and should not",
				"warning should be core:media/decode-skip / measured_decode_error / video_decoder, got []",
				"seconds should be 4, is 3",
			),
	)

private class Film(override val source: JsonObject) : VideoPlaylistItem, ScenarioSource {
	override val id: String = source.text("id").orEmpty()
	override val url: String = source.text("url").orEmpty()
	override val title: String? = source.text("title")
	override val durationSeconds: Double? = null
	override val progress: WatchProgress? =
		(source["progress"] as? JsonObject)?.let {
			WatchProgress(
				timestamp = it.text("timestamp")?.toLong(),
				percentage = it.number("percentage") ?: 0.0,
				time = it.number("time"),
			)
		}
	override val chapters: List<Chapter> =
		source["chapters"]?.jsonArray.orEmpty().map { it.jsonObject }.map {
			Chapter(startTime = requireNotNull(it.number("start")), title = it.text("title").orEmpty())
		}
	override val subtitles: List<SubtitleTrack> =
		source["subtitles"]?.jsonArray.orEmpty().map { it.jsonObject }.map {
			SubtitleTrack(
				id = it.text("url").orEmpty(),
				language = it.text("language").orEmpty(),
				label = it.text("label").orEmpty(),
				url = it.text("url"),
			)
		}
}

class VideoScenarioTest {
	@Test
	fun leavesToARealEngineWhatAScriptedOneCannotJudge() {
		val left: List<String> = scenariosFor("video").filterNot { it.runsWith(SCRIPTED_ENGINE) }.map { it.id }

		assertEquals(listOf("screen/hdr-only-on-a-plain-screen"), left)
	}

	@Test
	fun theSharedScenarios() = runTest {
		checkScenarios("video", KNOWN_BUGS) { engine, scope ->
			val backend = ScriptedVideoBackend(engine)
			val player =
				NMVideoPlayer(
					backend = backend,
					video = backend,
					scope = scope,
					fetcher = engine.server,
					storage = FakeStorage(),
					castSender = otherScreen,
				)
			ScenarioPlayer(
				player,
				::Film,
				subtitle = { index -> player.subtitle(player.subtitles().getOrNull(index)) },
				cycleSubtitles = { player.cycleSubtitles() },
			)
		}
	}
}
