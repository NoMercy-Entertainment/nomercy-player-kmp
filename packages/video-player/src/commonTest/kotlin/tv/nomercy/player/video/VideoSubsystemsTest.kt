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
import tv.nomercy.player.core.events.SubtitleStyle
import tv.nomercy.player.core.media.Chapter
import tv.nomercy.player.core.media.PlaylistItem
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.ports.SubtitleRenderer
import tv.nomercy.player.testing.FakeVideoBackend
import tv.nomercy.player.video.item.VideoPlaylistItem
import tv.nomercy.player.video.item.WatchProgress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

class VideoSubsystemsTest {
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
