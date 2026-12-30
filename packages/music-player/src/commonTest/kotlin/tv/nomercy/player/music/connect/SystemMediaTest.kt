// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.music.connect

import kotlinx.coroutines.test.runTest
import tv.nomercy.player.music.NMMusicPlayer
import tv.nomercy.player.music.Track
import tv.nomercy.player.music.TwoTrackBackend
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SystemMediaTest {
	// controls-1/passive-receiver-duration
	@Test
	fun thePassiveBarUsesTheRemoteDurationAndAdvancesBetweenFrames() =
		runTest {
			val backend = TwoTrackBackend()
			val channel = FakeMusicConnectChannel(deviceId = "phone")
			val player = NMMusicPlayer(backend, backend)
			val plugin = MusicConnectPlugin(player, channel, backgroundScope)
			player.setup()
			player.addPlugin(plugin)
			testScheduler.runCurrent()

			val frame =
				MusicPlayerState(
					deviceId = "screen",
					seq = 1,
					item = Track("a"),
					isPlaying = true,
					progressMs = 30_000,
					durationMs = 120_000,
				)
			channel.broadcast(frame)
			testScheduler.runCurrent()
			val start = plugin.mirror.value
			assertEquals(120_000L, start.durationMs)
			assertEquals(30_000L, start.positionMs)

			testScheduler.advanceTimeBy(1_000)
			testScheduler.runCurrent()
			val later = plugin.mirror.value
			assertEquals(start.durationMs, later.durationMs)
			assertTrue(later.positionMs in (start.positionMs + 1)..31_000L)
			assertEquals(0, backend.playCount)
			player.dispose()
		}
}
