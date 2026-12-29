// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.media.MediaItem
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.plugin.Plugin
import tv.nomercy.player.core.plugin.PluginManifest
import tv.nomercy.player.core.ports.FetchOptions
import tv.nomercy.player.core.ports.FetchResponse
import tv.nomercy.player.core.ports.Fetcher
import tv.nomercy.player.core.ports.LoadOptions
import tv.nomercy.player.testing.FakeMediaBackend
import tv.nomercy.player.testing.TestItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

private val FIRST = TestItem("a")
private val SECOND = TestItem("b")
private val THIRD = TestItem("c")

class WebShapedCallsTest {
	private class Titled : Plugin<Unit>() {
		companion object Manifest : PluginManifest {
			override val id: String = "titled"
			override val version: String = "1.0.0"
		}

		override val manifest: PluginManifest = Manifest
	}

	private class PlaylistFetcher(
		private val body: String,
	) : Fetcher {
		override suspend fun fetch(
			url: String,
			opts: FetchOptions,
		): FetchResponse = FetchResponse(status = 200, body = body)
	}

	private suspend fun TestScope.ready(backend: FakeMediaBackend = FakeMediaBackend()): ComposedPlayer {
		val player = ComposedPlayer(backend = backend, scope = backgroundScope)
		player.setup(PlayerConfig())
		return player
	}

	private fun ComposedPlayer.ids(): List<String> = queue().map { it.id }

	@Test
	fun oneItemJoinsTheQueueLikeAList() =
		runTest {
			val player = ready()

			player.queueAppend(SECOND)
			player.queuePrepend(FIRST)
			player.queueInsert(THIRD, 1)

			assertEquals(listOf("a", "c", "b"), player.ids())
		}

	@Test
	fun playItemTakesAnItemAnIndexOrACondition() =
		runTest {
			val player = ready()
			player.queue(listOf(FIRST, SECOND, THIRD))

			player.playItem(SECOND)
			assertEquals("b", player.item()?.id)

			player.playItem(2)
			assertEquals("c", player.item()?.id)

			player.playItem(matching = { it.id == "a" })
			assertEquals("a", player.item()?.id)
		}

	@Test
	fun theLoadOptionsReachTheEngine() =
		runTest {
			val backend = FakeMediaBackend()
			val player = ready(backend)
			player.queue(listOf(FIRST, SECOND))

			player.playItem("b", LoadOptions(startPositionMs = 5_000L))

			assertEquals(5_000L, backend.loadedOptions.last().startPositionMs)
		}

	@Test
	fun playNowStartsAtAnItemAnIndexOrACondition() =
		runTest {
			val player = ready()
			val items = listOf(FIRST, SECOND, THIRD)

			player.playNow(items, SECOND)
			assertEquals("b", player.item()?.id)

			player.playNow(items, 2)
			assertEquals("c", player.item()?.id)

			player.playNow(items, matching = { it.id == "a" })
			assertEquals("a", player.item()?.id)
		}

	@Test
	fun aPlaylistNeedsNoParser() =
		runTest {
			val body = """[{"id":"a","url":"https://example.test/a","title":"A","extra":1}]"""
			val player = ComposedPlayer(backend = FakeMediaBackend(), fetcher = PlaylistFetcher(body))

			player.loadQueue("https://example.test/list")

			assertEquals(listOf(MediaItem("a", "https://example.test/a", "A")), player.queue())
		}

	@Test
	fun aPluginTextIsAskedForUnderThePluginsName() =
		runTest {
			assertEquals("plugin.titled.title", ready().t(Titled(), "title"))
		}

	@Test
	fun setupAnswersThePlayer() =
		runTest {
			val player = ComposedPlayer(backend = FakeMediaBackend(), scope = backgroundScope)

			assertSame(player, player.setup())
		}
}
