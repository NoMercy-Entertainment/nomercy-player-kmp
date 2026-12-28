// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.cast

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.device.SourceContainer
import tv.nomercy.player.core.device.SourceOffer
import tv.nomercy.player.core.device.SourceVersion
import tv.nomercy.player.core.events.CastTarget
import tv.nomercy.player.core.media.PlaylistItem
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.testing.FakeVideoBackend
import tv.nomercy.player.video.NMVideoPlayer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CastOfAnOfferedItemTest {
	private data class Offered(
		override val offer: SourceOffer,
		override val id: String = "film",
		override val url: String = "",
		override val title: String? = null,
	) : PlaylistItem

	private val client = FakeTvControlClient()
	private val address = "https://example.com/film.mp4"
	private val version = SourceVersion("v:0", address, SourceContainer.MP4)
	private val target = CastTarget("dev-a", "Room screen")

	private suspend fun TestScope.plugin(item: PlaylistItem): Pair<NMVideoPlayer, VideoCastPlugin> {
		val backend = FakeVideoBackend()
		val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler))
		val plugin = VideoCastPlugin(RemoteVideoController(client, scope), scope, FakeCastWaker())
		val player = NMVideoPlayer(backend = backend, video = backend, castSender = plugin)
		player.setup(PlayerConfig())
		player.queue(listOf(item))
		player.addPlugin(plugin)
		return player to plugin
	}

	private fun launched(): List<String> = client.commands.filter { it.startsWith("launch:") }

	@Test
	fun theSourceThatPlaysNowIsHandedOn() =
		runTest {
			val item = Offered(SourceOffer("offer-1", listOf(version), emptyList()))
			val (player, plugin) = plugin(item)
			player.load(item)

			assertTrue(plugin.transfer(target, item, position = 0.0))

			assertTrue(launched().single().startsWith("launch:$address"), "got ${launched()}")
		}

	@Test
	fun theBestSourceIsHandedOnBeforeAnythingPlayed() =
		runTest {
			val item = Offered(SourceOffer("offer-1", listOf(version), emptyList()))
			val (_, plugin) = plugin(item)

			assertTrue(plugin.transfer(target, item, position = 0.0))

			assertTrue(launched().single().startsWith("launch:$address"), "got ${launched()}")
		}

	@Test
	fun withNoSourceNothingIsLaunched() =
		runTest {
			val item = Offered(SourceOffer("offer-2", emptyList(), emptyList()))
			val (_, plugin) = plugin(item)

			assertFalse(plugin.transfer(target, item, position = 0.0))

			assertEquals(emptyList(), launched())
		}
}
