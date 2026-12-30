// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.session

import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.controllers.ComposedPlayer
import tv.nomercy.player.core.plugin.MediaSessionPlugin
import tv.nomercy.player.core.plugin.PlayerTransportCommands
import tv.nomercy.player.core.ports.NoSystemTransport
import tv.nomercy.player.core.ports.NowPlaying
import tv.nomercy.player.testing.FakeVideoBackend
import tv.nomercy.player.testing.TestItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class SystemMediaTest {
	// system-setup/session-owner-registered
	@Test
	fun theRegisteredSessionPublishesTheCurrentVideoOnFirstPlay() =
		runTest {
			val player = ComposedPlayer(FakeVideoBackend(), scope = backgroundScope)
			val titles = mutableListOf<String>()
			val transport =
				object : NoSystemTransport() {
					override fun setNowPlaying(nowPlaying: NowPlaying) {
						titles += nowPlaying.title
					}
				}
			val session = VideoMediaSessionPlugin(PlayerTransportCommands(player, backgroundScope), { transport }, "en")
			val video = TestItem("film", url = "https://example.com/film.mp4", title = "Moonrise")
			player.addPlugin(session)
			player.setup()
			player.queue(listOf(video))
			player.play()

			assertSame(session, player.getPlugin(MediaSessionPlugin.Manifest.id))
			assertEquals(video.title, titles.last())
			player.dispose()
		}
}
