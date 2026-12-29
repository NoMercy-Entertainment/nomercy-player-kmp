// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package tv.nomercy.player.video

import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.device.SourceContainer
import tv.nomercy.player.core.device.SourceEvents
import tv.nomercy.player.core.device.SourceOffer
import tv.nomercy.player.core.device.SourceVersion
import tv.nomercy.player.core.errors.PlayerError
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.media.Chapter
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.ports.LoadOptions
import tv.nomercy.player.core.ports.SubtitleTrack
import tv.nomercy.player.testing.FakeVideoBackend
import tv.nomercy.player.video.item.SidecarTracksInput
import tv.nomercy.player.video.item.VideoPlaylistItem
import tv.nomercy.player.video.item.WatchProgress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class ReplaceSidecarTracksTest {
	private data class Film(
		override val subtitles: List<SubtitleTrack>,
		override val chapters: List<Chapter>,
		override val previewSpriteUrl: String?,
		override val id: String = "film",
		override val url: String = "https://example.com/film.m3u8",
		override val title: String? = null,
		override val durationSeconds: Double? = null,
		override val progress: WatchProgress? = null,
		override val offer: SourceOffer? = null,
	) : VideoPlaylistItem

	private class CountingBackend : FakeVideoBackend() {
		var loads: Int = 0
			private set

		override suspend fun load(
			url: String,
			opts: LoadOptions,
		) {
			loads += 1
			super.load(url, opts)
		}
	}

	private val backend = CountingBackend()
	private val previews = mutableListOf<String?>()

	private fun track(
		file: String,
		language: String,
		label: String = "Full",
	) = SubtitleTrack(
		id = "$file-$language-$label",
		language = language,
		label = label,
		url = "https://example.com/$file/$language-$label.vtt",
	)

	private fun other(vararg tracks: SubtitleTrack) =
		SidecarTracksInput(
			subtitles = tracks.toList(),
			chapters = listOf(Chapter(title = "Second", startTime = 0.0)),
			previewSpriteUrl = "https://example.com/two/previews.vtt",
		)

	private suspend fun TestScope.playing(defaultLanguage: String? = null): NMVideoPlayer {
		val player = NMVideoPlayer(backend, backend, backgroundScope)
		player.setup(PlayerConfig(defaultSubtitleLanguage = defaultLanguage))
		val first =
			Film(
				subtitles = listOf(track("one", "en"), track("one", "nl")),
				chapters = listOf(Chapter(title = "First", startTime = 0.0)),
				previewSpriteUrl = "https://example.com/one/previews.vtt",
			)
		player.queue(listOf(first))
		player.item(first.id)
		player.emit(CoreEvents.MediaReady, Unit)
		player.on(VideoEvents.Previews) { previews += it.url }
		runCurrent()
		return player
	}

	@Test
	fun theChosenFileSuppliesBothTracksAndChaptersWithoutReopening() =
		runTest {
			val player = NMVideoPlayer(backend, backend, backgroundScope)
			player.setup()
			val version = SourceVersion("v:1", "https://example.com/two.mp4", SourceContainer.MP4, fileId = "two")
			val offer = SourceOffer("offer", listOf(version), emptyList())
			val first = Film(listOf(track("one", "nl")), listOf(Chapter(0.0, title = "First")), null, offer = offer)
			val files = mapOf("two" to other(track("two", "en")))
			player.on(SourceEvents.Chosen) { choice ->
				val input = files.getValue(requireNotNull(choice.fileId))
				backgroundScope.launch { player.replaceSidecarTracks(input) }
			}

			player.queue(listOf(first))
			player.item(first.id)
			runCurrent()

			assertEquals(1, backend.loads)
			assertEquals(listOf("two-en-Full"), player.subtitles().map { it.id })
			assertEquals(listOf("Second"), player.chapters().map { it.title })
		}

	@Test
	fun theItemGetsTheFilesOfTheOtherFileWithoutALoad() =
		runTest {
			val player = playing()
			val loads: Int = backend.loads

			player.replaceSidecarTracks(other(track("two", "en")))
			runCurrent()

			assertEquals(loads, backend.loads)
			assertEquals(listOf("two-en-Full"), player.subtitles().map { it.id })
			assertEquals(listOf("Second"), player.chapters().map { it.title })
			assertEquals(listOf<String?>("https://example.com/two/previews.vtt"), previews)
		}

	@Test
	fun whatTheOtherFileLeavesOutIsGone() =
		runTest {
			val player = playing()

			player.replaceSidecarTracks(SidecarTracksInput())
			runCurrent()

			assertEquals(emptyList(), player.subtitles())
			assertEquals(emptyList(), player.chapters())
			assertEquals(listOf<String?>(null), previews)
		}

	@Test
	fun theLanguageAndKindTheViewerChoseStay() =
		runTest {
			val player = playing()
			player.subtitle(player.subtitles()[1])

			player.replaceSidecarTracks(other(track("two", "en"), track("two", "nl", "Signs"), track("two", "nl")))
			runCurrent()

			assertEquals("two-nl-Full", player.subtitle()?.id)
		}

	@Test
	fun subtitlesThatAreOffStayOff() =
		runTest {
			val player = playing(defaultLanguage = "en")
			player.subtitle(null)

			player.replaceSidecarTracks(other(track("two", "en")))
			runCurrent()

			assertNull(player.subtitle())
		}

	@Test
	fun theDefaultLanguageStartsWhenTheFirstFileDidNotHaveIt() =
		runTest {
			val player = playing(defaultLanguage = "de")

			player.replaceSidecarTracks(other(track("two", "en"), track("two", "de")))
			runCurrent()

			assertEquals("two-de-Full", player.subtitle()?.id)
		}

	@Test
	fun itRefusesWhenNoItemPlays() =
		runTest {
			val player = NMVideoPlayer(backend, backend, backgroundScope)
			player.setup(PlayerConfig())

			val error: PlayerError = assertFailsWith { player.replaceSidecarTracks(SidecarTracksInput()) }

			assertEquals("core:media-tracks/no-active-item", error.code.toString())
		}
}
