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

private const val NOT_WARNED = """event {"name":"warning"} did not come in order; "warning" came with []"""
private const val PLAYLIST = "https://media.example.com/stream/master.m3u8"
private const val FILE = "https://media.example.com/a.mp4"
private const val NOT_MISSED = "warning should be core:stream/media-absent / source_missing / server, got []"
private const val SOUND = "core:media/decode-fatal-all / measured_decode_error"

private fun retryDifference(opened: Int): String =
	"should have opened ${List(6) { PLAYLIST }}, opened ${List(opened) { PLAYLIST }}"

/** Known bugs of the video player. A fixed bug fails the test. */
private val KNOWN_BUGS: Map<String, List<String>> =
	BUGS_OF_EVERY_PLAYER +
		mapOf(
			// QueueController.kt:161, an item picked before ready is never loaded.
			"queue/starts-at-saved-place" to listOf("seconds should be 25, is 0"),
			// StreamRecovery exhausts its budget before the sixth open in this timed script.
			"line/retries-have-a-limit EXO" to listOf(retryDifference(3)),
			"line/retries-have-a-limit AVPLAYER" to listOf(retryDifference(2)),
			"line/retries-have-a-limit MPV" to listOf(retryDifference(2)),
			// FailureRecovery.reloadTarget selects the queue over the directly loaded item.
			"queue/direct-load-recovers" to
				listOf(
					"""event {"name":"mediaReady"} did not come in order; "mediaReady" came with []""",
					"should have opened [$FILE, $PLAYLIST, $PLAYLIST], opened [$FILE, $PLAYLIST, $FILE]",
				),
			// Only ExoPlayerVideoBackend.kt marks a lost piece; the Apple and mpv backends do not.
			"server/one-piece-missing AVPLAYER" to listOf(NOT_WARNED, NOT_MISSED),
			"server/one-piece-missing MPV" to listOf(NOT_WARNED, NOT_MISSED),
			// The scripted AVError names no track. Only the two reports before shutdown remain.
			"sound_decoder/broken-sound AVPLAYER" to
				listOf(
					"error should be $SOUND / sound_decoder, got " +
						"[$SOUND / video_decoder, $SOUND / video_decoder]",
				),
			// mpv jumps past damage inside its own playback: no load, so no second `playing` and no new place.
			"video_decoder/damaged-place MPV" to
				listOf(
					"""event {"name":"playing"} did not come in order; "playing" came with [kotlin.Unit]""",
					"seconds should be 4, is 3",
				),
		)

private class Film(
	override val source: JsonObject,
) : VideoPlaylistItem,
	ScenarioSource {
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
				format = it.text("url").orEmpty().substringAfterLast('.'),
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
	fun theSharedScenarios() =
		runTest {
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
					subtitle = { index -> player.subtitle(index) },
					cycleSubtitles = { player.cycleSubtitles() },
					playSegment = { end -> player.playSegment(SegmentBoundary("s", "intro", 0.0, end)) },
				)
			}
		}
}
