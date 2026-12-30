// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.music.lyrics

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.ItemChange
import tv.nomercy.player.core.media.MediaItem
import tv.nomercy.player.testing.FakePlayer
import tv.nomercy.player.testing.testPlugin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class LyricsProgressTest {
	private val options = LyricsOptions(getLyricsUrl = { "https://example.com/${it.id}.lrc" })

	private class Songs : LyricsSource {
		val requests = mutableListOf<String>()
		val first = CompletableDeferred<String>()
		var canceled = false

		override suspend fun fetch(url: String): String {
			requests += url
			if (url.endsWith("first.lrc")) {
				try {
					return first.await()
				} finally {
					canceled = !first.isCompleted
				}
			}
			return "[00:00.50]Morning\n[00:02.50]Sunrise"
		}
	}

	private fun song(id: String) = ItemChange(item = MediaItem(id = id, url = "https://example.com/$id.mp3"), index = 0)

	// controls-1/lyrics-fetched-once
	@Test
	fun changingSongsFetchesExactlyOneFileForTheNewSong() =
		runTest {
			val source = Songs()
			source.first.complete("[00:00.00]Night")
			val lyrics = LyricsPlugin(source, options)
			testPlugin(lyrics, FakePlayer(scope = this)) { player, _ ->
				player.emit(CoreEvents.Item, song("first"))
				runCurrent()
				assertEquals(
					"Night",
					lyrics
						.all()
						.single()
						.payload.text,
				)
				player.emit(CoreEvents.Item, song("second"))
				runCurrent()
				assertEquals(listOf("https://example.com/first.lrc", "https://example.com/second.lrc"), source.requests)
				assertEquals(listOf("Morning", "Sunrise"), lyrics.all().map { it.payload.text })
			}
		}

	// subtitles/lyrics-fetched-once
	@Test
	fun twoViewsShareOneFetchPerSongAndCancelThePreviousRequest() =
		runTest {
			val source = Songs()
			val lyrics = LyricsPlugin(source, options)
			testPlugin(lyrics, FakePlayer(scope = this)) { player, _ ->
				val views = List(2) { mutableListOf<Int>() }
				val listeners = views.map { view -> player.on(LyricsEvents.LoadedOnPlayer) { count -> view += count } }
				try {
					player.emit(CoreEvents.Item, song("first"))
					runCurrent()
					assertEquals(listOf("https://example.com/first.lrc"), source.requests)
					player.emit(CoreEvents.Item, song("second"))
					runCurrent()
					assertEquals(listOf("https://example.com/first.lrc", "https://example.com/second.lrc"), source.requests)
					assertEquals(listOf(listOf(2), listOf(2)), views)
					assertTrue(source.canceled, "the previous song still has a request in flight")
				} finally {
					listeners.forEach { it.dispose() }
					source.first.complete("[00:00.00]Night")
				}
			}
		}
}
