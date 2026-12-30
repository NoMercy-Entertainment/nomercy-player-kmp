// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.music.connect

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.plus
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.music.Crossfade
import tv.nomercy.player.music.MusicEvents
import tv.nomercy.player.music.NMMusicPlayer
import tv.nomercy.player.music.Track
import tv.nomercy.player.music.TwoTrackBackend
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class VolumeRoutingTest {
	private val channel = FakeMusicConnectChannel()
	private val here = channel.deviceId

	private suspend fun TestScope.connectedPlayer(): NMMusicPlayer {
		val backend = TwoTrackBackend()
		val player = NMMusicPlayer(backend, backend, backgroundScope)
		val scope = backgroundScope + UnconfinedTestDispatcher(testScheduler)
		val plugin =
			object : MusicConnectPlugin(player, channel, scope) {
				override fun nowMs(): Long = 10_000

				override fun serverNowMs(): Long = nowMs()
			}
		player.setup()
		player.addPlugin(plugin)
		testScheduler.runCurrent()
		return player
	}

	private suspend fun TestScope.receive(frame: MusicPlayerState) {
		channel.broadcast(frame)
		testScheduler.runCurrent()
	}

	// sound-queue/volume-own-gated-by-track-staleness
	@Test
	fun aStaleTrackStillDeliversThisDevicesVolume() =
		runTest {
			val player = connectedPlayer()
			val first = MusicPlayerState(deviceId = here, seq = 1, item = Track("first"), isPlaying = true, durationMs = 200_000)
			receive(first)
			receive(first.copy(seq = 2, item = Track("second")))
			player.emit(MusicEvents.CrossfadeStart, Crossfade(from = player.item(), to = Track("third"), duration = 3.0))
			testScheduler.runCurrent()

			receive(first.copy(seq = 3, serverTimeMs = 9_000, deviceVolumes = mapOf(here to 34)))

			assertEquals("second", player.item()?.id)
			assertEquals(34, player.volume())
		}

	// sound-queue/volume-repeats-or-changes-alone
	@Test
	fun idleMirrorsKeepTheirOwnLevelAndNeverEchoVolume() =
		runTest {
			val player = connectedPlayer()
			val frame =
				MusicPlayerState(
					deviceId = "other",
					seq = 1,
					item = Track("paused"),
					volumePercentage = 81,
					deviceVolumes = mapOf(here to 23, "other" to 81),
				)
			receive(frame)
			assertEquals(23, player.volume())
			repeat(4) { index ->
				testScheduler.advanceTimeBy(5_000)
				receive(frame.copy(seq = index + 2L))
				assertEquals(23, player.volume())
			}
			assertEquals(emptyList(), channel.sent)
		}
}
