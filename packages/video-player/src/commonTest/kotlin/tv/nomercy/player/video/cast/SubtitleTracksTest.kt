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
import tv.nomercy.player.core.controllers.InMemoryStorage
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.SubtitleStyle
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.plugins.cast.CastReceiverSettings
import tv.nomercy.player.core.plugins.cast.CastTrack
import tv.nomercy.player.core.plugins.cast.CastTrackType
import tv.nomercy.player.core.plugins.cast.GoogleCastControl
import tv.nomercy.player.core.ports.AudioTrack
import tv.nomercy.player.core.ports.SubtitleTrack
import tv.nomercy.player.testing.FakeVideoBackend
import tv.nomercy.player.video.NMVideoPlayer
import tv.nomercy.player.video.VideoItem
import tv.nomercy.player.video.cast.receiver.sidecars
import tv.nomercy.player.video.item.VideoPlaylistItem
import tv.nomercy.player.video.item.WatchProgress
import tv.nomercy.player.video.preferences.VideoPreferencesScene
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

private const val SERVER = "https://example.com"
private const val FULL = "English (Full)"
private const val SIGNS = "English (Signs)"
private const val STYLE_KEY = "nmplayer-video-preferences-subtitle-style"

private object Episode : VideoPlaylistItem {
	override val id = "episode"
	override val url = "$SERVER/video.m3u8"
	override val title = "Episode"
	override val durationSeconds = 120.0
	override val progress: WatchProgress? = null
	override val subtitles =
		listOf(
			SubtitleTrack("full", "en", FULL, format = "ass", url = "$SERVER/en.full.ass"),
			SubtitleTrack("sign", "en", SIGNS, format = "ass", url = "$SERVER/en.sign.ass"),
			SubtitleTrack("text", "en", SIGNS, format = "vtt", url = "$SERVER/en.sign.vtt"),
		)
}

internal class SubtitleTracksTest : VideoPreferencesScene() {
	private suspend fun TestScope.cast(player: NMVideoPlayer): Room {
		val room = Room(this)
		player.addPlugin(CastSenderPlugin(player, backgroundScope, room.sender))
		runCurrent()
		room.cast.join()
		runCurrent()
		return room
	}

	// subtitles/cast-carries-subtitle-choice
	@Test
	fun theActiveCastFileIsTheChosenEnglishSignsAssTrack() =
		runTest {
			val backend = FakeVideoBackend()
			val player = NMVideoPlayer(backend, backend, backgroundScope)
			player.setup(PlayerConfig(baseUrl = SERVER))
			player.queue(listOf(Episode))
			player.load(Episode)
			runCurrent()
			player.subtitle(player.subtitles().single { it.id == "sign" })
			val load = cast(player).cast.loads.single()
			val data = Json.parseToJsonElement(load.customData.orEmpty()).jsonObject
			val active = data.getValue("activeSubtitle")
			val tracks = data.getValue("subtitles").jsonArray
			val selected = tracks.single { it.jsonObject.getValue("id") == active }.jsonObject
			assertEquals("en", selected.getValue("language").jsonPrimitive.content)
			assertEquals(SIGNS, selected.getValue("name").jsonPrimitive.content)
			assertEquals("ass", selected.getValue("format").jsonPrimitive.content)
			assertEquals("$SERVER/en.sign.ass", selected.getValue("url").jsonPrimitive.content)
			assertEquals(emptyList(), load.activeTrackIds)
			val received = assertNotNull(load.sidecars().chosen)
			assertEquals(Episode.subtitles.single { it.id == "sign" }.copy(id = received.id), received)
		}

	// subtitles/remote-names-the-exact-track
	@Test
	fun theRemoteSendsAndReflectsTheExactVariantWhenTheTvOrderDiffers() =
		runTest {
			val backend = FakeVideoBackend()
			val full = SubtitleTrack("full", "en", FULL)
			val signs = SubtitleTrack("sign", "en", SIGNS)
			backend.subtitleTracks = listOf(signs, full)
			val player = NMVideoPlayer(backend, backend, backgroundScope)
			player.setup(PlayerConfig())
			player.queue(listOf(VideoItem(Episode.id, Episode.url)))
			player.play()
			runCurrent()
			val room = cast(player)
			val tracks = listOf(CastTrack(41L, CastTrackType.TEXT, "en", FULL), CastTrack(73L, CastTrackType.TEXT, "en", SIGNS))
			val receiver = assertNotNull(room.cast.senderEvents)
			// A new cast starts with the sender's choice. The next report is a TV edit.
			receiver.onSettings(CastReceiverSettings(tracks = tracks))
			runCurrent()
			receiver.onSettings(CastReceiverSettings(tracks = tracks, activeTrackIds = listOf(41L)))
			runCurrent()
			assertEquals(full, player.subtitle())
			player.subtitle(signs)
			runCurrent()
			val sent =
				room.cast.controls
					.filterIsInstance<GoogleCastControl.ActiveTracks>()
					.single()
			assertEquals(listOf(73L), sent.trackIds)
			receiver.onSettings(CastReceiverSettings(tracks = tracks, activeTrackIds = listOf(73L)))
			runCurrent()
			assertEquals(signs, player.subtitle())
			receiver.onSettings(CastReceiverSettings(tracks = tracks, activeTrackIds = listOf(41L)))
			runCurrent()
			assertEquals(full, player.subtitle())
		}

	// subtitles/account-default-language-reaches-player
	@Test
	fun playbackStartsWithIndependentAudioAndCaptionLanguages() =
		runTest {
			val backend = FakeVideoBackend()
			backend.subtitleTracks = listOf(english, dutch)
			backend.audio = listOf(AudioTrack("en", "en", "English"), audioJapanese)
			val player = NMVideoPlayer(backend, backend, backgroundScope)
			player.setup(PlayerConfig(defaultAudioLanguage = "jpn", defaultSubtitleLanguage = "nld"))
			runCurrent()
			player.emit(CoreEvents.MediaReady, Unit)
			runCurrent()
			assertEquals(audioJapanese, player.audioTrack())
			assertEquals(dutch, player.subtitle())
		}

	// subtitles/style-fields-same-everywhere
	@Test
	fun webPreferencesRestoreEveryFieldIncludingBothBackgrounds() =
		runTest {
			val storage = InMemoryStorage()
			storage.set(
				STYLE_KEY,
				"""{"fontSize":150,"fontFamily":"serif","textColor":"cyan","textOpacity":75,
					"backgroundColor":"blue","backgroundOpacity":50,"edgeStyle":"outline",
					"areaColor":"green","windowOpacity":25}""",
			)
			val session = rig(storage = storage)
			try {
				session.plugin.awaitWrites()
				val expected = SubtitleStyle(150, "serif", "cyan", 75, "blue", 50, "outline", "green", 25)
				assertEquals(expected, session.player.subtitleStyle())
			} finally {
				session.player.dispose()
			}
		}

	// subtitles/style-preference-kept-and-synced
	@Test
	fun aStyleEditSurvivesRestartAndTransferToAnotherStore() =
		runTest {
			val local = InMemoryStorage()
			val chosen = SubtitleStyle(fontSize = 125, textColor = "yellow", backgroundOpacity = 75)
			val first = rig(storage = local)
			try {
				first.plugin.awaitWrites()
				first.player.subtitleStyle(chosen)
				first.plugin.awaitWrites()
			} finally {
				first.player.dispose()
			}
			val remote = InMemoryStorage()
			remote.set(STYLE_KEY, assertNotNull(local.get(STYLE_KEY)))
			for (storage in listOf(local, remote)) {
				val reopened = rig(storage = storage)
				try {
					reopened.plugin.awaitWrites()
					assertEquals(chosen, reopened.player.subtitleStyle())
				} finally {
					reopened.player.dispose()
				}
			}
		}
}
