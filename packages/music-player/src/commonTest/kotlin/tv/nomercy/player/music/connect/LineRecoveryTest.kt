// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.music.connect

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.core.ports.EngineFailure
import tv.nomercy.player.music.ConnectBackend
import tv.nomercy.player.music.NMMusicPlayer
import tv.nomercy.player.music.Track
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class LineRecoveryTest {
	// picture/failed-handoff-told
	@Test
	fun aMissingHandoffTrackStopsHereAndTellsTheServer() =
		runTest {
			val backend = ConnectBackend()
			val channel = FakeMusicConnectChannel()
			val player = NMMusicPlayer(backend)
			val scope = CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler))
			player.setup()
			player.addPlugin(MusicConnectPlugin(player, channel, scope))
			testScheduler.runCurrent()
			val track = Track("missing", "https://example.com/missing.flac")

			channel.broadcast(MusicPlayerState(deviceId = channel.deviceId, seq = 1, item = track, isPlaying = true))
			testScheduler.runCurrent()
			assertEquals(listOf(track.url), backend.loadedUrls)
			val missing = EngineFailure("ERROR_CODE_IO_BAD_HTTP_STATUS", 404)
			backend.fire(CanonicalBackendEvent.ERROR, missing)
			testScheduler.runCurrent()

			assertEquals(listOf(ConnectCommand.STOP), channel.sent.filter { it == ConnectCommand.STOP })
			assertEquals(PlayState.STOPPED, player.playState())
			player.dispose()
		}
}
