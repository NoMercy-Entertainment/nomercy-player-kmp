// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package tv.nomercy.player.video.cast

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.core.plugins.cast.CastMediaInfo
import tv.nomercy.player.core.plugins.cast.CastPlaybackState
import tv.nomercy.player.core.plugins.cast.CastSenderEvents
import tv.nomercy.player.core.plugins.cast.CastSenderOptions
import tv.nomercy.player.core.plugins.cast.CastSession
import tv.nomercy.player.core.ports.BackendState
import tv.nomercy.player.testing.FakeVideoBackend
import tv.nomercy.player.video.NMVideoPlayer
import tv.nomercy.player.video.VideoItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Port of the web cast backend tests: while casting the TV is the only output and the clock follows it. */
class CastSenderRemoteTest {
	private class FakeSession : CastSession {
		var loaded: CastMediaInfo? = null
		var loadedAt: Double = -1.0
		val commands: MutableList<String> = mutableListOf()
		private var listener: ((CastSenderEvents) -> Unit)? = null

		override fun isConnected(): Boolean = false

		override fun deviceName(): String? = null

		override suspend fun connect() = Unit

		override suspend fun disconnect() = Unit

		override suspend fun load(
			media: CastMediaInfo,
			positionSeconds: Double,
		) {
			loaded = media
			loadedAt = positionSeconds
		}

		override suspend fun play() {
			commands += "play"
		}

		override suspend fun pause() {
			commands += "pause"
		}

		override suspend fun stop() {
			commands += "stop"
		}

		override suspend fun seekTo(positionSeconds: Double) {
			commands += "seek:$positionSeconds"
		}

		override suspend fun setVolume(level: Double) {
			commands += "volume:$level"
		}

		override suspend fun setMuted(muted: Boolean) {
			commands += "muted:$muted"
		}

		override fun observe(listener: (CastSenderEvents) -> Unit): () -> Unit {
			this.listener = listener
			return { this.listener = null }
		}

		fun report(event: CastSenderEvents) {
			listener?.invoke(event)
		}
	}

	private class LocalBackend : FakeVideoBackend() {
		var playing: Boolean = false

		override suspend fun play() {
			playing = true
			super.play()
		}

		override fun pause() {
			playing = false
			super.pause()
		}

		override fun state(): BackendState = if (playing) BackendState.PLAYING else BackendState.PAUSED
	}

	private class Rig(
		val player: NMVideoPlayer,
		val local: LocalBackend,
		val session: FakeSession,
	)

	private fun TestScope.eager(): CoroutineScope = CoroutineScope(UnconfinedTestDispatcher(testScheduler))

	private suspend fun TestScope.castingAt(
		seconds: Double,
		items: List<VideoItem> = listOf(VideoItem("a"), VideoItem("b")),
	): Rig {
		val local = LocalBackend()
		val player = NMVideoPlayer(local, local, scope = backgroundScope)
		player.setup()
		player.queue(items)
		player.play()
		player.time(seconds)
		testScheduler.runCurrent()

		val session = FakeSession()
		player.addPlugin(CastSenderPlugin(player, eager(), session, CastSenderOptions(resumeLocalOnDisconnect = true)))
		testScheduler.runCurrent()
		session.report(CastSenderEvents.Connected("Living room"))
		testScheduler.runCurrent()
		return Rig(player, local, session)
	}

	@Test
	fun connectingSilencesTheLocalVideoAndStartsTheReceiverWhereThePlayerWas() =
		runTest {
			val rig = castingAt(30.0)

			assertEquals(false, rig.local.playing, "the phone kept playing next to the TV")
			assertEquals("https://example.test/a.m3u8", rig.session.loaded?.contentId)
			assertEquals(30.0, rig.session.loadedAt)
			assertEquals(0f, rig.local.volume(), "the local video was audible during the cast")
		}

	@Test
	fun thePlayersOwnTransportReachesTheReceiver() =
		runTest {
			val rig = castingAt(30.0)
			val localPlays = rig.local.playCount

			rig.player.pause()
			rig.player.play()
			rig.player.time(90.0)
			testScheduler.runCurrent()

			assertEquals(listOf("pause", "play", "seek:90.0"), rig.session.commands)
			assertEquals(localPlays, rig.local.playCount, "the local video was played during the cast")
		}

	@Test
	fun thePlayersTimeAndStateFollowTheReceiver() =
		runTest {
			val rig = castingAt(30.0)

			rig.session.report(CastSenderEvents.RemoteState(120.0, CastPlaybackState.PLAYING))
			val playingAt = rig.player.time()
			rig.session.report(CastSenderEvents.RemoteState(125.0, CastPlaybackState.PAUSED))

			assertEquals(120.0, playingAt, CLOCK_SLACK_SECONDS)
			assertEquals(125.0, rig.player.time(), CLOCK_SLACK_SECONDS)
			assertEquals(PlayState.PAUSED, rig.player.playState())
		}

	@Test
	fun stopCastingResumesLocallyAtTheReceiverPositionAndKeepsItPaused() =
		runTest {
			val rig = castingAt(30.0)
			rig.session.report(CastSenderEvents.RemoteState(200.0, CastPlaybackState.PAUSED))
			val localPlays = rig.local.playCount

			rig.session.report(CastSenderEvents.Disconnected)
			testScheduler.runCurrent()

			assertSame(rig.local, rig.player.backend(), "the cast backend was left in front of the local one")
			assertEquals(200.0, rig.local.seekedTo.last())
			assertEquals(localPlays, rig.local.playCount, "a paused receiver came back playing")
			assertEquals(1f, rig.local.volume(), "the viewer's volume was not given back")
			assertEquals(PlayState.PAUSED, rig.player.playState())
		}

	@Test
	fun stopCastingFromAPlayingReceiverPlaysLocally() =
		runTest {
			val rig = castingAt(30.0)
			rig.session.report(CastSenderEvents.RemoteState(210.0, CastPlaybackState.PLAYING))

			rig.session.report(CastSenderEvents.Disconnected)
			testScheduler.runCurrent()

			assertEquals(210.0, rig.local.seekedTo.last())
			assertTrue(rig.local.playing, "a playing receiver came back paused")
		}

	// casting/first-update
	@Test
	fun theLocalClockAndPlayingStateRemainReadableUntilTheReceiverAnswers() =
		runTest {
			val rig = castingAt(30.0)

			assertEquals(30.0, rig.player.time(), CLOCK_SLACK_SECONDS)
			assertEquals(PlayState.PLAYING, rig.player.playState())
		}

	// casting/finished-return
	@Test
	fun aCompletedFilmDoesNotRestartAtTheEndWhenTheReceiverLeaves() =
		runTest {
			val rig = castingAt(30.0, listOf(VideoItem("film")))
			rig.session.report(CastSenderEvents.RemoteState(240.0, CastPlaybackState.ENDED))
			testScheduler.runCurrent()
			val seeks = rig.local.seekedTo.size

			rig.session.report(CastSenderEvents.Disconnected)
			testScheduler.runCurrent()

			assertEquals(false, rig.local.playing)
			assertTrue(240.0 !in rig.local.seekedTo.drop(seeks), "the finished position was restored")
		}

	// casting/blob-source
	@Test
	fun aSenderOnlyAddressNeverReachesTheReceiver() =
		runTest {
			val local = VideoItem("local", url = "blob:https://example.com/00000000-0000-4000-8000-000000000001")
			val rig = castingAt(0.0, listOf(local))

			assertEquals(null, rig.session.loaded)
		}

	private companion object {
		// The player's clock carries a playing position forward between reports.
		const val CLOCK_SLACK_SECONDS: Double = 0.5
	}
}
