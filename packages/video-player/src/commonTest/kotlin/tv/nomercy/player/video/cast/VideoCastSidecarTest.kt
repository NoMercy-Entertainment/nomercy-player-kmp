// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package tv.nomercy.player.video.cast

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.plugins.cast.CastErrorCodes
import tv.nomercy.player.core.plugins.cast.CastException
import tv.nomercy.player.core.plugins.cast.CastReceiverSettings
import tv.nomercy.player.core.plugins.cast.CastSenderEventKeys
import tv.nomercy.player.core.plugins.cast.CastTrack
import tv.nomercy.player.core.plugins.cast.CastTrackType
import tv.nomercy.player.core.plugins.cast.GoogleCastControl
import tv.nomercy.player.core.plugins.cast.GoogleCastLoad
import tv.nomercy.player.core.ports.SubtitleTrack
import tv.nomercy.player.testing.FakeVideoBackend
import tv.nomercy.player.video.NMVideoPlayer
import tv.nomercy.player.video.item.VideoPlaylistItem
import tv.nomercy.player.video.item.WatchProgress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

private data class Subtitled(
	override val id: String = "film",
	override val url: String = "/films/film.mpd",
	override val title: String? = "A film",
	override val durationSeconds: Double? = null,
	override val progress: WatchProgress? = null,
	override val subtitles: List<SubtitleTrack> =
		listOf(
			SubtitleTrack("s-en", "en", "English", url = "/subs/en.vtt"),
			SubtitleTrack("s-nl", "nl", "Dutch", url = "/subs/nl.ass"),
		),
) : VideoPlaylistItem

private class Casting(
	val room: Room,
	val player: NMVideoPlayer,
) {
	val load: GoogleCastLoad get() = room.cast.loads.single()
}

private suspend fun TestScope.castingWith(chosen: Int?): Casting {
	val room = Room(this)
	val backend = FakeVideoBackend()
	val player = NMVideoPlayer(backend, backend, scope = backgroundScope)
	player.setup(PlayerConfig(baseUrl = "https://media.example.com"))
	player.queue(listOf(Subtitled()))
	player.load(Subtitled())
	runCurrent()
	player.subtitle(chosen?.let { player.subtitles()[it] })
	player.addPlugin(CastSenderPlugin(player, backgroundScope, room.sender))
	runCurrent()
	room.cast.join()
	runCurrent()
	return Casting(room, player)
}

/** The item's subtitle files travel with the load, by the web sender's rules. */
class VideoCastSidecarTest {
	// cast-behavior 19
	@Test
	fun aVttFileIsATextTrackAndTheChosenOneIsActiveAtOnce() =
		runTest {
			val load: GoogleCastLoad = castingWith(chosen = 0).load

			assertEquals(
				listOf(
					CastTrack(
						1,
						CastTrackType.TEXT,
						"en",
						"English",
						url = "https://media.example.com/subs/en.vtt",
						contentType = "text/vtt",
					),
				),
				load.tracks,
			)
			assertEquals(listOf(1L), load.activeTrackIds)
		}

	// cast-behavior 19
	@Test
	fun anotherKindTravelsInCustomDataForAReceiverThatDrawsIt() =
		runTest {
			val load: GoogleCastLoad = castingWith(chosen = 1).load
			val data = Json.parseToJsonElement(load.customData.orEmpty()).jsonObject
			val file =
				data
					.getValue("subtitles")
					.jsonArray
					.single()
					.jsonObject

			assertEquals("https://media.example.com/subs/nl.ass", file.getValue("url").jsonPrimitive.content)
			assertEquals("ass", file.getValue("format").jsonPrimitive.content)
			assertEquals("Dutch", file.getValue("name").jsonPrimitive.content)
			assertEquals("2", data.getValue("activeSubtitle").jsonPrimitive.content)
			assertEquals(emptyList(), load.activeTrackIds)
		}

	// cast-behavior 19
	@Test
	fun aTelevisionThatCannotDrawTheKindSaysSo() =
		runTest {
			val casting: Casting = castingWith(chosen = null)
			val codes: MutableList<Pair<String, String?>> = mutableListOf()
			casting.player.on(CastSenderEventKeys.FailedOnPlayer) {
				codes += (it.error as CastException).code to it.reason
			}
			casting.room.cast.senderEvents?.onSettings(
				CastReceiverSettings(tracks = listOf(CastTrack(1, CastTrackType.TEXT, "en", "English"))),
			)
			runCurrent()

			casting.player.subtitle(casting.player.subtitles()[1])
			runCurrent()

			assertEquals(
				listOf<Pair<String, String?>>(
					CastErrorCodes.UNSUPPORTED to "cast-tracks-failed-unsupported-kind",
				),
				codes,
			)
			assertNull(casting.player.subtitle())
			assertEquals(
				emptyList(),
				casting.room.cast.controls
					.filterIsInstance<GoogleCastControl.ActiveTracks>(),
			)
		}
}
