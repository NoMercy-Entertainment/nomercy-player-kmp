// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.music.connect

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.core.player.VolumeState
import tv.nomercy.player.core.ports.TransitionBackend
import tv.nomercy.player.music.ConnectBackend
import tv.nomercy.player.music.NMMusicPlayer
import tv.nomercy.player.music.Track
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

internal const val HERE = "device-a"
internal const val THERE = "device-b"
internal const val SERVER_TIME = 1_000_000L
internal val song = Track("song", "https://example.com/song")
internal val otherSong = Track("other", "https://example.com/other")

internal fun sessionFrame(
	sequence: Long,
	device: String? = HERE,
	playing: Boolean = true,
	position: Long = 12_000,
) = MusicPlayerState(
	deviceId = device,
	seq = sequence,
	item = song,
	isPlaying = playing,
	progressMs = position,
	durationMs = 200_000,
)

@OptIn(ExperimentalCoroutinesApi::class)
internal class SessionRig(
	private val scope: TestScope,
	fade: TransitionBackend? = null,
	deviceId: String = HERE,
) {
	val backend = ConnectBackend()
	val channel = FakeMusicConnectChannel(deviceId = deviceId, serverTime = SERVER_TIME)
	val player = NMMusicPlayer(backend, fade, scope = scope.backgroundScope)
	val plugin: MusicConnectPlugin =
		object : MusicConnectPlugin(player, channel, scope.backgroundScope) {
			override fun nowMs(): Long = this@SessionRig.scope.testScheduler.currentTime
		}

	suspend fun attach() {
		player.setup()
		player.addPlugin(plugin)
		scope.runCurrent()
	}

	suspend fun receive(frame: MusicPlayerState) {
		channel.broadcast(frame)
		scope.runCurrent()
	}

	suspend fun start() {
		player.queue(listOf(song, otherSong))
		plugin.startPlayback("album", "collection", song.id)
		player.play()
		scope.runCurrent()
	}

	fun finishLoad() {
		backend.finishLoading()
		scope.runCurrent()
	}
}

internal suspend fun TestScope.session(
	fade: TransitionBackend? = null,
	deviceId: String = HERE,
): SessionRig = SessionRig(this, fade, deviceId).also { it.attach() }

@OptIn(ExperimentalCoroutinesApi::class)
class SessionClaimsTest {
	// line-start/connect-active-device-stale
	@Test
	fun playClaimsThisDeviceAfterMissingEmptyOrLateAnnouncements() =
		runTest {
			for (announcement in listOf(null, sessionFrame(3, null), sessionFrame(3, ""))) {
				val rig = session()
				rig.player.queue(listOf(song))
				if (announcement != null) {
					rig.receive(sessionFrame(2, THERE))
					rig.receive(announcement.copy(isPlaying = false))
					rig.receive(sessionFrame(1, THERE))
				}
				rig.player.play()
				runCurrent()
				assertEquals(listOf("changeDevice:$HERE", "play"), rig.channel.sent)
				assertTrue(rig.plugin.isActiveDevice)
				assertEquals(PlayState.PLAYING, rig.player.playState())
			}
		}

	// line-start/connect-claim-answer-old-track
	@Test
	fun aClaimAnswerNamingThePreviousSongLeavesTheLocalSongPlaying() =
		runTest {
			val rig = session()
			rig.start()
			val opened = rig.backend.loadedUrls.toList()
			rig.receive(sessionFrame(1).copy(item = otherSong, serverTimeMs = SERVER_TIME - 100))
			assertEquals(song.id, rig.player.item()?.id)
			assertEquals(opened, rig.backend.loadedUrls)
			assertEquals(PlayState.PLAYING, rig.player.playState())
		}

	// line-start/connect-sequence-not-reset
	@Test
	fun reconnectAcceptsZeroAndTheNextNumberFromTheNewServer() =
		runTest {
			val rig = session()
			rig.receive(sessionFrame(90, THERE))
			rig.player.removePlugin(rig.plugin)
			rig.player.addPlugin(rig.plugin)
			runCurrent()
			rig.receive(sessionFrame(0, THERE, position = 1_000))
			assertEquals(1_000L, rig.plugin.mirror.value.positionMs)
			rig.receive(sessionFrame(1, HERE, position = 2_000))
			assertTrue(rig.plugin.isActiveDevice)
			assertEquals(2.0, rig.backend.currentTime())
		}

	// line-start/connect-takeover-double-play
	@Test
	fun onlyTheOldDevicePlaysUntilTheServerMovesPlayback() =
		runTest {
			val receiver = session()
			val sender = session(deviceId = THERE)
			sender.receive(sessionFrame(1, THERE))
			receiver.receive(sessionFrame(1, THERE))
			receiver.channel.changeDevice(HERE)
			receiver.player.play()
			runCurrent()
			assertEquals(PlayState.PLAYING, sender.player.playState())
			assertEquals(0, receiver.backend.playCount)
			sender.receive(sessionFrame(2))
			receiver.receive(sessionFrame(2))
			assertEquals(PlayState.PAUSED, sender.player.playState())
			assertEquals(PlayState.PLAYING, receiver.player.playState())
		}

	// sound-queue/handoff-activation-swallowed
	@Test
	fun theConfirmationOpensTheMirroredSongAtTheTransferredPosition() =
		runTest {
			val rig = session()
			rig.receive(sessionFrame(1, THERE))
			assertTrue(rig.backend.loadedUrls.isEmpty())
			rig.channel.changeDevice(HERE)
			rig.receive(sessionFrame(2, position = 43_000))
			assertTrue(rig.plugin.isActiveDevice)
			assertEquals(listOf(song.url), rig.backend.loadedUrls)
			assertEquals(43.0, rig.backend.currentTime())
			assertEquals(PlayState.PLAYING, rig.player.playState())
		}

	// sound-queue/handoff-load-ends-after-remote-stop
	@Test
	fun aLateLoadCannotRestartAStoppedSession() =
		runTest {
			val rig = session()
			rig.backend.holdTheNextLoad()
			rig.receive(sessionFrame(1))
			assertTrue(rig.plugin.isActiveDevice)
			rig.receive(sessionFrame(2, playing = false).copy(item = null))
			rig.finishLoad()
			assertEquals(DeviceRole.NONE, rig.plugin.role)
			assertEquals(0, rig.backend.playCount)
			assertFalse(rig.player.playState() == PlayState.PLAYING)
		}

	// sound-queue/handoff-play-during-load-refused
	@Test
	fun theLastPlayOrPauseDuringLoadingDecidesWhetherTheSongStarts() =
		runTest {
			for (play in listOf(true, false)) {
				val rig = session()
				rig.backend.holdTheNextLoad()
				rig.receive(sessionFrame(1, playing = !play))
				rig.receive(sessionFrame(2, playing = play))
				assertEquals(0, rig.backend.playCount)
				rig.finishLoad()
				assertEquals(listOf(song.url), rig.backend.loadedUrls)
				assertEquals(play, rig.player.playState() == PlayState.PLAYING)
				assertEquals(if (play) 1 else 0, rig.backend.playCount)
			}
		}

	// sound-queue/start-takeover-optimistic
	@Test
	fun aLocalStartWhileAnotherDevicePlaysWaitsForConfirmationToUnmute() =
		runTest {
			val rig = session()
			rig.receive(sessionFrame(1, THERE))
			rig.player.mute()
			rig.start()
			assertTrue("changeDevice:$HERE" in rig.channel.sent)
			assertFalse(rig.plugin.isActiveDevice)
			assertEquals(VolumeState.MUTED, rig.player.volumeState())
			assertEquals(0, rig.backend.playCount)
			rig.receive(sessionFrame(2))
			assertTrue(rig.plugin.isActiveDevice)
			assertFalse(rig.player.volumeState() == VolumeState.MUTED)
			assertEquals(PlayState.PLAYING, rig.player.playState())
		}
}
