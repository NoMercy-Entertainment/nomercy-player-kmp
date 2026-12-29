// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.music

import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.media.PlaylistItem
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.music.queue.SimilarityEngine
import tv.nomercy.player.music.queue.SimilarityQuery
import tv.nomercy.player.testing.FakeMediaBackend
import tv.nomercy.player.testing.TestItem
import kotlin.test.Test
import kotlin.test.assertEquals

class MusicSubsystemsTest {
	private class Echo : SimilarityEngine<PlaylistItem> {
		override val id: String = "echo"

		override suspend fun findSimilar(
			seed: PlaylistItem,
			options: SimilarityQuery,
		): List<PlaylistItem> = List(options.limit ?: 1) { seed }
	}

	private val track = TestItem(id = "a", url = "https://music.test/a.mp3")

	@Test
	fun similarAsksTheGivenEngineAboutTheCurrentItem() =
		runTest {
			val player = NMMusicPlayer(FakeMediaBackend(), scope = backgroundScope)
			player.setup(PlayerConfig(), MusicSubsystems(similarityEngine = Echo()))
			assertEquals(emptyList(), player.similar())

			player.queue(listOf(track))

			assertEquals(listOf("a", "a"), player.similar(SimilarityQuery(limit = 2)).map { it.id })
		}

	@Test
	fun similarIsEmptyWithoutAnEngine() =
		runTest {
			val player = NMMusicPlayer(FakeMediaBackend(), scope = backgroundScope)
			player.setup()

			player.queue(listOf(track))

			assertEquals(emptyList(), player.similar())
		}
}
