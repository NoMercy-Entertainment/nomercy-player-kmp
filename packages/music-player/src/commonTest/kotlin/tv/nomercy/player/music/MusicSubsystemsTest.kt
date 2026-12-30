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
import tv.nomercy.player.core.player.CrossfadeDefaults
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.ports.CrossfadeCurve
import tv.nomercy.player.core.ports.LoadOptions
import tv.nomercy.player.music.queue.SimilarityEngine
import tv.nomercy.player.music.queue.SimilarityQuery
import tv.nomercy.player.music.queue.SimilarityQueryOptions
import tv.nomercy.player.testing.FakeAudioBackend
import tv.nomercy.player.testing.FakeMediaBackend
import tv.nomercy.player.testing.TestItem
import kotlin.test.Test
import kotlin.test.assertEquals

class MusicSubsystemsTest {
	@Test
	fun factoryCreatesTheEngineUsedByThePlayer() =
		runTest {
			val engine = FakeAudioBackend()
			val player = NMMusicPlayer(backendFactory = { engine })
			assertEquals(engine, player.backend())
			player.dispose()
		}

	private class Echo : SimilarityEngine<PlaylistItem> {
		override val id: String = "echo"

		override suspend fun findSimilar(
			seed: PlaylistItem,
			options: SimilarityQuery,
		): List<PlaylistItem> = List(options.limit ?: 1) { seed }
	}

	private val track = TestItem(id = "a", url = "https://music.test/a.mp3")

	@Test
	fun nextSlotLoadsTheSecondaryTrack() =
		runTest {
			val engine = TwoTrackBackend()
			val player = NMMusicPlayer(engine, engine, scope = backgroundScope)
			player.load(track, LoadOptions(slot = "next"))
			assertEquals(true, player.isPrepared(track.id))
			player.dispose()
		}

	@Test
	fun theIncomingTrackStartsAtTheRequestedMillisecond() =
		runTest {
			val engine = TwoTrackBackend()
			val player = NMMusicPlayer(engine, engine, scope = backgroundScope)
			player.setup()
			assertEquals(1.5, CrossfadeOptions(1.5).duration)
			assertEquals(0.0, CrossfadeOptions().startAt)
			assertEquals(0.5, CrossfadeOptions().copy(startAtMs = 500L).startAt)
			assertEquals(1.25, CrossfadeOptions(startAt = 1_250L).startAt)
			assertEquals(8_030L, CrossfadeOptions(startAt = 8.03).startAtMs)
			player.crossfadeToSource(track.url, CrossfadeOptions(startAt = 1.25))
			assertEquals(1_250L, engine.primedAtMs)
			assertEquals(3_000L, engine.fadedForMs)
			player.dispose()
		}

	@Test
	fun theFadeUsesTheSetupDurationAndCurve() =
		runTest {
			val engine = TwoTrackBackend()
			val player = NMMusicPlayer(engine, engine, scope = backgroundScope)
			val defaults = CrossfadeDefaults(duration = 1.5, curve = CrossfadeCurve.LINEAR)
			assertEquals(null, PlayerConfig().crossfadeDefaults)
			player.setup(PlayerConfig(crossfadeDefaults = defaults))
			player.queue(listOf(track, TestItem("b")))
			player.crossfadeTo(player.queue().last())
			assertEquals(1_500L, engine.fadedForMs)
			assertEquals("crossfade:LINEAR", engine.calls.last())
			player.dispose()
		}

	@Test
	fun aSetupEngineHandlesTheOpeningTrack() =
		runTest {
			val player = NMMusicPlayer(FakeMediaBackend(), scope = backgroundScope)
			assertEquals(null, PlayerConfig().similarityEngine)
			player.setup(PlayerConfig(playlist = listOf(track), similarityEngine = Echo()))
			assertEquals(listOf(track, track), player.similar(SimilarityQuery(limit = 2)))
			player.dispose()
		}

	@Test
	fun similarAsksTheGivenEngineAboutTheCurrentItem() =
		runTest {
			val player = NMMusicPlayer(FakeMediaBackend(), scope = backgroundScope)
			player.setup(PlayerConfig(), MusicSubsystems(similarityEngine = Echo()))
			assertEquals(emptyList(), player.similar())

			player.queue(listOf(track))

			assertEquals(listOf("a"), player.similar(SimilarityQueryOptions()).map { it.id })
			assertEquals(listOf("a", "a"), player.similar(SimilarityQueryOptions(limit = 2)).map { it.id })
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
