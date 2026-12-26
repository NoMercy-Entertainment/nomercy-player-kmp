// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.music.gapless

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.plus
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.music.connect.FakeMusicConnectChannel
import tv.nomercy.player.music.connect.MusicConnectPlugin
import tv.nomercy.player.music.connect.MusicPlayerState
import tv.nomercy.player.music.queue.AutoAdvanceOptions
import tv.nomercy.player.testing.TestItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A real fade and the server's frames around it, with this device the active one. */
class GaplessConnectTest {
	private val fade = AutoAdvanceOptions(crossfade = true, crossfadeDuration = 3.0)

	private class ConnectedRig(
		val rig: GaplessRig<SlotEngine>,
		val items: List<TestItem>,
		private val channel: FakeMusicConnectChannel,
	) {
		private var seq: Long = 0

		suspend fun frame(
			id: String,
			deviceId: String = HERE,
			isPlaying: Boolean = true,
			serverTimeMs: Long? = null,
		) {
			val at: Int = items.indexOfFirst { it.id == id }
			channel.broadcast(
				MusicPlayerState(
					deviceId = deviceId,
					seq = ++seq,
					item = items[at],
					playlist = items.drop(at + 1),
					isPlaying = isPlaying,
					durationMs = 200_000,
					serverTimeMs = serverTimeMs,
				),
			)
			rig.settle()
		}

		fun loadsOf(id: String): Int = rig.engine.loads().count { it.startsWith("load:$id@") }
	}

	private suspend fun TestScope.connected(
		ids: List<String> = listOf("a", "b", "c", "d"),
		opts: AutoAdvanceOptions = fade,
	): ConnectedRig {
		val rig = gaplessRig(SlotEngine(), ids = ids, opts = null, autoStart = false)
		val channel = FakeMusicConnectChannel(deviceId = HERE)
		val scope = backgroundScope + UnconfinedTestDispatcher(testScheduler)
		rig.player.addPlugin(MusicConnectPlugin(rig.player, channel, scope))
		rig.register(opts)
		val connected = ConnectedRig(rig, rig.player.queue().map { TestItem(it.id) }, channel)
		connected.frame(ids.first())
		return connected
	}

	private fun ConnectedRig.fadeHalfway() {
		rig.tickToRemaining(2.5)
		rig.pass(ONE_SECOND)
		assertTrue(rig.player.isTransitioning(), "precondition: fading, ${rig.engine.log}")
	}

	private fun ConnectedRig.fadeIntoNext() {
		fadeHalfway()
		rig.pass(TEN_SECONDS)
	}

	// B4: the server catches up after the fade: nothing reloads.
	@Test
	fun b4_theFrameAfterTheFadeReloadsNothing() =
		runTest {
			val session = connected()
			session.fadeIntoNext()

			session.frame("b")

			assertEquals(
				"b",
				session.rig.player
					.item()
					?.id,
			)
			assertEquals(0, session.loadsOf("b"))
			assertEquals(listOf("b"), session.rig.engine.audible())
		}

	// B6: the frame lands while the fade runs: the cursor goes to exactly that track.
	@Test
	fun b6_theFrameDuringTheFadeMovesTheCursorToThatTrackAndReloadsNothing() =
		runTest {
			val session = connected()
			session.fadeHalfway()

			session.frame("b")
			assertEquals(
				"b",
				session.rig.player
					.item()
					?.id,
			)
			session.rig.pass(TEN_SECONDS)

			assertEquals(
				"b",
				session.rig.player
					.item()
					?.id,
			)
			assertEquals(0, session.loadsOf("b"))
			assertEquals(listOf("b"), session.rig.engine.audible())
		}

	// A fade is over once the cursor followed it: a later pick of that track is a real track change.
	@Test
	fun aLaterServerPickOfTheFadedTrackLoadsIt() =
		runTest {
			val session = connected()
			session.fadeIntoNext()
			session.frame("b")
			session.frame("c")
			assertEquals(listOf("c"), session.rig.engine.audible(), "precondition")

			session.frame("b")

			assertEquals(1, session.loadsOf("b"), "the cursor says b, the audio is still c")
			assertEquals(listOf("b"), session.rig.engine.audible())
		}

	// The same, when the server never named the faded track in between.
	@Test
	fun aServerPickOfTheFadedTrackLoadsItWhenItsOwnFrameNeverCame() =
		runTest {
			val session = connected()
			session.fadeIntoNext()
			session.frame("c")

			session.frame("b")

			assertEquals(listOf("b"), session.rig.engine.audible())
		}

	// The user moved on before the server's frame about the fade arrived: that frame is old news.
	@Test
	fun aLateFrameAboutTheFadeDoesNotUndoTheUsersNext() =
		runTest {
			val session = connected()
			session.fadeIntoNext()
			session.rig.player.next()
			session.rig.settle()

			session.frame("b", serverTimeMs = 1)

			assertEquals(
				"c",
				session.rig.player
					.item()
					?.id,
				"an old frame moved the cursor off the audio",
			)
			assertEquals(listOf("c"), session.rig.engine.audible())
		}

	// A canceled fade left the audio on the old track: the server naming the next one is a load.
	@Test
	fun theServerMovingOnAfterACanceledFadeLoadsTheTrack() =
		runTest {
			val session = connected()
			session.fadeHalfway()
			session.rig.player.cancelCrossfade()

			session.frame("b")
			session.rig.pass(TEN_SECONDS)

			assertEquals(
				"b",
				session.rig.player
					.item()
					?.id,
			)
			assertEquals(listOf("b"), session.rig.engine.audible(), "the cursor says b, the audio is still a")
		}

	// K1 through Connect: a frame names an id the queue holds twice.
	@Test
	fun k1_aTrackQueuedTwiceIsNotPlayedAThirdTime() =
		runTest {
			val session = connected(listOf("a", "a", "b"))
			session.fadeIntoNext()
			session.frame("a")

			session.rig.end()

			assertEquals(
				"b",
				session.rig.player
					.item()
					?.id,
			)
			assertEquals(listOf("b"), session.rig.engine.audible())
		}

	// D8: a passive device whose engine reports an end moves nothing; the server drives.
	@Test
	fun d8_aPassiveDeviceDoesNotAdvanceOnItsOwn() =
		runTest {
			val session = connected()
			session.frame("a", deviceId = "dev-other")
			assertEquals(PlayState.PAUSED, session.rig.player.playState(), "precondition: passive")
			val loads: List<String> = session.rig.engine.loads()

			session.rig.end()

			assertEquals(
				"a",
				session.rig.player
					.item()
					?.id,
			)
			assertEquals(loads, session.rig.engine.loads())
		}

	private suspend fun TestScope.connectedWithBPrepared(): ConnectedRig {
		val session = connected(opts = AutoAdvanceOptions(prepareNext = true))
		session.rig.tickToRemaining(9.0)
		assertEquals(
			"b",
			session.rig.engine.standby
				?.track,
			"precondition: prepared",
		)
		return session
	}

	private fun ConnectedRig.assertPlaysBWithoutALoad() {
		assertEquals("b", rig.player.item()?.id)
		assertEquals(0, loadsOf("b"))
		assertEquals(listOf("b"), rig.engine.audible())
		assertEquals(PlayState.PLAYING, rig.player.playState())
	}

	@Test
	fun theFrameAfterACleanAdvanceReloadsNothing() =
		runTest {
			val session = connectedWithBPrepared()
			session.rig.end()

			session.frame("b")

			session.assertPlaysBWithoutALoad()
		}

	// The server's own clock can call the next track before this engine reports its end.
	@Test
	fun aFrameThatNamesThePreparedTrackBeforeTheEndStartsItWithoutALoad() =
		runTest {
			val session = connectedWithBPrepared()

			session.frame("b")

			session.assertPlaysBWithoutALoad()
		}

	@Test
	fun aPausedFrameThatNamesThePreparedTrackStaysSilent() =
		runTest {
			val session = connectedWithBPrepared()

			session.frame("b", isPlaying = false)

			assertEquals(
				"b",
				session.rig.player
					.item()
					?.id,
			)
			assertEquals(emptyList(), session.rig.engine.audible())
			assertEquals(emptyList(), session.rig.engine.fades(), "the prepared track sounded for a moment")
		}

	private fun ConnectedRig.holdTheStart(): CompletableDeferred<Unit> {
		val gate: CompletableDeferred<Unit> = CompletableDeferred()
		rig.engine.startGate = gate
		return gate
	}

	@Test
	fun aDeviceThatTurnsPassiveWhileTheTrackStartsStaysSilent() =
		runTest {
			val session = connectedWithBPrepared()
			val gate = session.holdTheStart()
			session.rig.end()

			session.frame("b", deviceId = "dev-other")
			session.rig.open(gate)

			assertEquals(emptyList(), session.rig.engine.audible())
			assertEquals(PlayState.PAUSED, session.rig.player.playState())
			val rig = session.rig
			assertEquals("b", rig.player.item()?.id)
		}

	@Test
	fun theFrameThatNamesTheStartingTrackReloadsNothing() =
		runTest {
			val session = connectedWithBPrepared()
			val gate = session.holdTheStart()
			session.rig.end()

			session.frame("b")
			session.rig.open(gate)

			session.assertPlaysBWithoutALoad()
		}

	// The server called the next track, and the old one reaches its end before that track sounds.
	@Test
	fun anEndWhileTheServersTrackStartsSkipsNothing() =
		runTest {
			val session = connectedWithBPrepared()
			val gate = session.holdTheStart()
			session.frame("b")

			session.rig.end()
			session.rig.open(gate)

			session.assertPlaysBWithoutALoad()
		}

	private companion object {
		const val HERE = "dev-a"
		const val ONE_SECOND = 1_000L
		const val TEN_SECONDS = 10_000L
	}
}
