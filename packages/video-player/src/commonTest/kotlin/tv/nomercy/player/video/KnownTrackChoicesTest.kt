// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.ports.QualityLevel
import tv.nomercy.player.core.ports.SubtitleTrack
import tv.nomercy.player.testing.FakeFetcher
import tv.nomercy.player.testing.FakeVideoBackend
import tv.nomercy.player.testing.TestItem
import tv.nomercy.player.video.item.VideoPlaylistItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class KnownTrackChoicesTest {
	private val backend = FakeVideoBackend()
	private val english = SubtitleTrack("one", "en", "English")
	private val dutch = SubtitleTrack("two", "nl", "Dutch")
	private val sidecar = dutch.copy(url = "https://example.com/nl.vtt")
	private val first = TestItem("first", "https://example.com/first.mp4")
	private val second = TestItem("second", "https://example.com/second.mp4")

	private suspend fun TestScope.start(
		language: String? = null,
		tracks: List<SubtitleTrack> = listOf(english, dutch),
	): NMVideoPlayer {
		backend.subtitleTracks = tracks
		val player = NMVideoPlayer(backend, backend, backgroundScope)
		player.queue(listOf(first, second))
		player.setup(PlayerConfig(defaultSubtitleLanguage = language))
		player.play()
		testScheduler.runCurrent()
		return player
	}

	// tracks/priority
	@Test
	fun theViewerLanguageBeatsTheConfiguredDefaultOnTheNextItem() =
		runTest {
			val player = start("en")
			assertEquals(english, player.subtitle())
			player.subtitle(dutch)
			backend.chosenSubtitle = null
			val replacement = dutch.copy(id = "next")
			backend.subtitleTracks = listOf(replacement, english)
			player.next()
			testScheduler.runCurrent()
			assertEquals(replacement, player.subtitle())
		}

	// tracks/no-match
	@Test
	fun cyclingCaptionsAfterALanguageMissEnablesTheFirstTrack() =
		runTest {
			val player = start("fr")
			assertNull(player.subtitle())
			player.cycleSubtitles()
			assertEquals(english, player.subtitle())
		}

	// tracks/shared-id
	@Test
	fun anExternalTrackCanShareAnEmbeddedIdWithoutReplacingIt() =
		runTest {
			val player = start(tracks = listOf(english))
			val external = sidecar.copy(id = english.id)
			player.addSubtitleTrack(external)
			assertEquals(listOf(english, external), player.subtitles())
			player.removeSubtitleTrack(external.id)
			assertEquals(listOf(english), player.subtitles())
		}

	// tracks/missing-text-uri
	@Test
	fun aPlaylistSkipsOnlyTheSubtitleWithoutAnAddress() =
		runTest {
			val item =
				object : VideoPlaylistItem {
					override val id = first.id
					override val url = first.url
					override val title = first.title
					override val durationSeconds = 120.0
					override val progress = null
					override val subtitles = listOf(english, sidecar)
				}
			val player = NMVideoPlayer(backend, backend, backgroundScope)
			player.setup()
			player.queue(listOf(item))
			assertEquals(listOf(sidecar), player.subtitles())
		}

	// tracks/failed-load
	@Test
	fun aFailedDownloadDoesNotAnnounceRemovalOfAnUnlistedTrack() =
		runTest {
			backend.subtitleTracks = listOf(english)
			val fetcher = FakeFetcher().respondWith(status = 404, body = "")
			val player = NMVideoPlayer(backend, backend, backgroundScope, fetcher = fetcher)
			player.setup()
			assertEquals(listOf(english), player.subtitles())
			val lists = mutableListOf<List<Any?>>()
			val warnings = mutableListOf<String>()
			player.on(CoreEvents.Subtitles) { lists += it.tracks }
			player.on(CoreEvents.Warning) { warnings += it.code }
			player.subtitle(sidecar)
			testScheduler.runCurrent()
			assertEquals(listOf("subtitle:sidecar-load-failed"), warnings)
			assertEquals(emptyList(), lists)
			assertEquals(listOf(english), player.subtitles())
		}

	// quality/no-reselect
	@Test
	fun selectingThePinnedQualityAgainSendsOnlyOneSwitch() =
		runTest {
			val switches = mutableListOf<QualityLevel?>()
			val engine =
				object : FakeVideoBackend() {
					override fun quality(level: QualityLevel?) {
						switches += level
						super.quality(level)
					}
				}
			val high = QualityLevel(1080, 5_000_000, "avc1")
			engine.levels = listOf(QualityLevel(480, 900_000, "avc1"), high)
			val player = NMVideoPlayer(engine, engine, backgroundScope)
			player.setup()
			player.quality(1)
			assertEquals(high, player.quality())
			player.quality(high.copy())
			assertEquals(listOf<QualityLevel?>(high), switches)
		}
}
