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
import kotlinx.coroutines.yield
import tv.nomercy.player.core.cues.SpriteCue
import tv.nomercy.player.core.events.SubtitleStyle
import tv.nomercy.player.core.media.Chapter
import tv.nomercy.player.core.media.PlaylistItem
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.ports.IdGenerator
import tv.nomercy.player.core.ports.QualityLevel
import tv.nomercy.player.core.ports.SubtitleRenderer
import tv.nomercy.player.core.ports.SubtitleTrack
import tv.nomercy.player.core.ports.ThumbnailSource
import tv.nomercy.player.testing.FakeVideoBackend
import tv.nomercy.player.video.input.RecordingPlayerCommands
import tv.nomercy.player.video.item.VideoPlaylistItem
import tv.nomercy.player.video.item.WatchProgress
import tv.nomercy.player.video.touch.TouchZonesPlugin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

class VideoSubsystemsTest {
	private class Frames : ThumbnailSource {
		val held = mutableListOf<String>()

		override suspend fun load(item: PlaylistItem): Boolean {
			held.add(item.id)
			return true
		}

		override fun lookup(timeSeconds: Double): SpriteCue? =
			if (timeSeconds in 0.0..5.0) SpriteCue(0.0, 5.0, "https://example.com/${held.single()}", 0, 0, 160, 90) else null

		override fun unload() {
			held.clear()
		}
	}

	@Test
	fun thumbnailsFollowTheCurrentItemAndReleaseOnDispose() =
		runTest {
			assertNull(PlayerConfig().thumbnailSource)
			val frames = Frames()
			val player = player()
			player.setup(PlayerConfig(thumbnailSource = { frames }))
			player.queue(listOf(Film()))
			yield()
			assertEquals("https://example.com/film", player.thumbnailAt(4.0)?.url)
			assertNull(player.thumbnailAt(7.0))
			player.clearThumbnails()
			assertNull(player.thumbnailAt(4.0))
			assertEquals(emptyList(), frames.held)
			player.queue(listOf(Film(id = "next")))
			yield()
			assertEquals("https://example.com/next", player.thumbnailAt(1.0)?.url)
			player.dispose()
			assertEquals(emptyList(), frames.held)
		}

	private data class Film(
		override val id: String = "film",
		override val url: String = "https://films.test/film.m3u8",
		override val title: String? = "Film",
		override val durationSeconds: Double? = 900.0,
		override val progress: WatchProgress? = null,
		override val chapters: List<Chapter> = listOf(Chapter(startTime = 0.0, title = "Inline")),
	) : VideoPlaylistItem

	private class OwnChapters : ChapterSource {
		var unloaded = 0

		override suspend fun load(item: PlaylistItem): List<Chapter> = listOf(Chapter(startTime = 0.0, title = "Own"))

		override fun current(timeSeconds: Double): Chapter? = null

		override fun all(): List<Chapter> = emptyList()

		override fun unload() {
			unloaded += 1
		}
	}

	private class MemoryStore(
		var kept: SubtitleStyle?,
	) : SubtitleStyleStore {
		override suspend fun load(): SubtitleStyle? = kept

		override suspend fun save(style: SubtitleStyle) {
			kept = style
		}

		override suspend fun clear() {
			kept = null
		}
	}

	private fun TestScope.player(): NMVideoPlayer {
		val backend = FakeVideoBackend()
		return NMVideoPlayer(backend, backend, scope = backgroundScope)
	}

	@Test
	fun videoSourcesCanBeSetDirectlyOnThePlayerConfig() =
		runTest {
			val source = OwnChapters()
			val saved = SubtitleStyle().copy(fontSize = 140)
			val renderer =
				object : SubtitleRenderer<CharSequence> {
					override fun render(markup: String): CharSequence = markup.uppercase()
				}
			val player = player()
			player.setup(
				PlayerConfig(
					chapterSource = { source },
					subtitleRenderer = renderer,
					subtitleStyleStore = MemoryStore(saved),
					playlist = listOf(Film()),
				),
			)
			yield()
			assertEquals("TEST", player.subtitleRenderer?.render("test"))
			assertEquals(saved, player.subtitleStyle())
			assertEquals(listOf("Own"), player.chapters().map { it.title })
			player.dispose()
			assertEquals(1, source.unloaded)
		}

	@Test
	fun pictureDefaultsStayUniformAndOutsideTheater() =
		runTest {
			val player = player()
			player.setup()
			assertEquals(Stretching.Uniform, player.aspectRatio())
			assertEquals(TheaterState.OFF, player.theater())
			assertNull(player.quality())
			player.dispose()
		}

	@Test
	fun setupChoosesThePictureFitAndTheaterMode() =
		runTest {
			val player = player()
			player.setup(PlayerConfig(stretching = "fill", theaterDefault = true))
			assertEquals(Stretching.Fill, player.aspectRatio())
			assertEquals(TheaterState.ON, player.theater())
			player.dispose()
		}

	@Test
	fun setupQualityWaitsForTheEngineLevels() =
		runTest {
			val backend = FakeVideoBackend()
			val player = NMVideoPlayer(backend, backend, scope = backgroundScope)
			backend.levels = listOf(QualityLevel(height = 720, bitrate = 2_000_000, codec = "avc1"))
			player.setup(PlayerConfig(defaultQuality = 0, playlist = listOf(Film())))
			assertEquals(backend.levels.first(), backend.quality())
			player.dispose()
		}

	@Test
	fun aRuntimeSubtitleWithoutAnIdUsesTheSetupGenerator() =
		runTest {
			val player = player()
			val generator =
				object : IdGenerator {
					override fun next(): String = "english"
				}
			assertNull(PlayerConfig().idGenerator)
			player.setup(PlayerConfig(idGenerator = generator, playlist = listOf(Film())))
			val added = player.addSubtitleTrack(SubtitleTrack(id = "", language = "en", label = "English"))
			assertEquals("subtitle-runtime-english", added.id)
			assertEquals(added, player.subtitles().last())
			player.dispose()
		}

	@Test
	fun theCenterTapCanLeavePlaybackAlone() =
		runTest {
			val player = player()
			val recorder = RecordingPlayerCommands()
			val zones = TouchZonesPlugin(recorder.commands)
			assertEquals(false, PlayerConfig().disableClickToPause)
			player.setup(PlayerConfig(disableClickToPause = true))
			player.addPlugin(zones)
			zones.tap(0.5f, 0.5f, 100L)
			assertEquals(emptyList(), recorder.calls)
			player.dispose()
		}

	@Test
	fun aGivenChapterSourceReplacesTheItemsChaptersAndIsUnloadedOnDispose() =
		runTest {
			val source = OwnChapters()
			val player = player()
			player.setup(PlayerConfig(), VideoSubsystems(chapterSource = { source }))

			player.queue(listOf(Film()))
			yield()

			assertEquals(listOf("Own"), player.chapters().map { it.title })
			player.dispose()
			assertEquals(1, source.unloaded)
		}

	@Test
	fun aGivenStyleStoreSetsTheStyleAndKeepsEachChange() =
		runTest {
			val saved = SubtitleStyle().copy(fontSize = 140)
			val store = MemoryStore(saved)
			val player = player()

			player.setup(PlayerConfig(), VideoSubsystems(subtitleStyleStore = store))
			yield()
			assertEquals(saved, player.subtitleStyle())

			player.subtitleStyle(saved.copy(fontSize = 60))
			yield()
			assertEquals(60, store.kept?.fontSize)
		}

	@Test
	fun aGivenSubtitleRendererIsWhatTheViewGets() =
		runTest {
			val renderer =
				object : SubtitleRenderer<CharSequence> {
					override fun render(markup: String): CharSequence = markup
				}
			val player = player()

			player.setup(PlayerConfig(), VideoSubsystems(subtitleRenderer = renderer))

			assertSame(renderer, player.subtitleRenderer)
		}

	@Test
	fun withoutGivenPartsTheBuiltInOnesStay() =
		runTest {
			val player = player()
			player.setup()

			player.queue(listOf(Film()))
			yield()

			assertEquals(listOf("Inline"), player.chapters().map { it.title })
			assertNull(player.subtitleRenderer)
		}
}
