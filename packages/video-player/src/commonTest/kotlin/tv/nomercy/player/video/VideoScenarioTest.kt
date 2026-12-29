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
import tv.nomercy.player.scenarios.ScenarioPlayer
import tv.nomercy.player.scenarios.ScriptedVideoBackend
import tv.nomercy.player.scenarios.checkScenarios
import tv.nomercy.player.scenarios.number
import tv.nomercy.player.scenarios.scenarioServer
import tv.nomercy.player.scenarios.text
import tv.nomercy.player.testing.FakeStorage
import tv.nomercy.player.video.item.VideoPlaylistItem
import tv.nomercy.player.video.item.WatchProgress
import kotlin.test.Test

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
private const val NOT_PAST = "seconds should be 13, is 12"
private const val SOUND = "core:media/decode-fatal-all / measured_decode_error"

/** Known bugs: what goes wrong today against the right promise. A fixed bug fails the test. */
private val KNOWN_BUGS: Map<String, List<String>> =
	mapOf(
		// BackendBridge.kt:493, a fatal engine error sends no itemFailed and leaves the player playing.
		"container/empty-playlist EXO" to listOf(NOT_FAILED, STILL_PLAYING),
		// AppleFailures.kt:92, MpvVideoBackend.kt: no final mark, so the empty playlist is loaded again.
		"container/empty-playlist AVPLAYER" to
			listOf(NOT_FAILED, "$EMPTY unexplained_error / null]", STILL_PLAYING, OPENED_TWICE),
		"container/empty-playlist MPV" to
			listOf(NOT_FAILED, "$EMPTY source_corrupt / container]", STILL_PLAYING, OPENED_TWICE),
		// BackendBridge.kt:595, an engine with no frame signal says playing before firstFrame.
		"lifecycle/play-reaches-media-ready" to
			listOf("""event {"name":"playing"} did not come in order; "playing" came with [kotlin.Unit]"""),
		// PlayerContext.kt:353, mediaReady goes out when load returns, before the engine read the length.
		"lifecycle/length-known-before-ready" to
			listOf("""event {"name":"mediaReady"} did not come in order; "mediaReady" came with [kotlin.Unit]"""),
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
		// TimeController.kt:254, a jump of one second is slewed, so time() still tells the old place.
		"video_decoder/damaged-place EXO" to listOf(NOT_PAST),
		"video_decoder/damaged-place AVPLAYER" to listOf(NOT_PAST),
		// MpvVideoBackend.kt:626, mpv names a black picture only, which ends the item with no skip.
		"video_decoder/damaged-place MPV" to
			listOf(
				NOT_WARNED,
				"\"error\" came and should not",
				"warning should be core:media/decode-skip / measured_decode_error / video_decoder, got []",
				NOT_PAST,
			),
	)

private class Film(private val source: JsonObject) : VideoPlaylistItem {
	override val id: String = source.text("id").orEmpty()
	override val url: String = source.text("url").orEmpty()
	override val title: String? = source.text("title")
	override val durationSeconds: Double? = null
	override val progress: WatchProgress? = null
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
	fun theSharedScenarios() = runTest {
		checkScenarios("video", KNOWN_BUGS) { engine, scope ->
			val backend = ScriptedVideoBackend(engine)
			val player =
				NMVideoPlayer(
					backend = backend,
					video = backend,
					scope = scope,
					fetcher = scenarioServer,
					storage = FakeStorage(),
				)
			ScenarioPlayer(player, ::Film) { index -> player.subtitle(player.subtitles().getOrNull(index)) }
		}
	}
}
