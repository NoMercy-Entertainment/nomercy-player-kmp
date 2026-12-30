// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.plugins.audio

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.controllers.ComposedPlayer
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.PlaySource
import tv.nomercy.player.core.player.CastState
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.ports.FocusChange
import tv.nomercy.player.core.ports.FocusLossKind
import tv.nomercy.player.core.ports.FocusRequestResult
import tv.nomercy.player.core.ports.fakes.FakeAudioFocusPort
import tv.nomercy.player.testing.FakeMediaBackend
import tv.nomercy.player.testing.TestItem
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// The plugin over the real event bus, the same shape MediaSessionPluginTest
// and PlayerTransportCommandsTest use and for the same reason: the mapping
// from a core event to a focus decision is the whole plugin, and a fake bus
// would let a renamed event pass silently.
//
// Wired via [audioFocusPlugin] against a real [ComposedPlayer] rather than
// recording lambdas for pause/resume — the property under test is
// specifically whether this plugin's own pause()/play() calls, round-tripping
// through the real player and back onto CoreEvents, are told apart from the
// viewer's. A pair of plain recording lambdas would not exercise that round
// trip at all.
class AudioFocusPluginTest {
	// ProcessPlaybackOwner is a process-wide singleton, so a claim left
	// standing from one test is the next test's stale second player.
	@AfterTest
	fun resetProcessOwner() {
		ProcessPlaybackOwner.resetForTest()
	}

	// Runs what is launched into it straight away — audioFocusPlugin's pause
	// and resume launch rather than await, on purpose, so this is what lets a
	// test read the result on the next line rather than pumping a scheduler.
	private fun TestScope.eager(): CoroutineScope = CoroutineScope(UnconfinedTestDispatcher(testScheduler))

	private class Wiring(
		val player: ComposedPlayer,
		val port: FakeAudioFocusPort,
		val duckGains: MutableList<Float>,
		val playCount: MutableList<Unit>,
		val pauseCount: MutableList<Unit>,
	)

	private class FocusRecordingBackend : FakeMediaBackend() {
		val told: MutableList<Boolean> = mutableListOf()

		override fun audioFocusLost(isLost: Boolean) {
			told += isLost
		}
	}

	private suspend fun TestScope.wire(
		backend: FakeMediaBackend = FakeMediaBackend(),
		port: FakeAudioFocusPort = FakeAudioFocusPort(),
	): Wiring {
		val duckGains = mutableListOf<Float>()
		val playCount = mutableListOf<Unit>()
		val pauseCount = mutableListOf<Unit>()
		val player = ComposedPlayer(backend = backend, scope = backgroundScope)
		player.setup(PlayerConfig())
		player.queue(listOf(TestItem("a")))
		player.on(CoreEvents.Play) { playCount += Unit }
		player.on(CoreEvents.Pause) { pauseCount += Unit }
		player.addPlugin(audioFocusPlugin(player, eager(), duck = { duckGains += it }, openPort = { port }))
		return Wiring(player, port, duckGains, playCount, pauseCount)
	}

	@Test
	fun aRemoteSessionLeavesLocalSoundAndFocusAloneUntilReclaimed() =
		runTest {
			val local = wire()
			val remote = wire()
			local.player.emit(CoreEvents.Play, PlaySource())
			remote.player.castState(CastState.CONNECTED)
			remote.player.emit(CoreEvents.Play, PlaySource())
			assertEquals(false, remote.port.requested)
			assertEquals(0, local.pauseCount.size)
			local.player.emit(CoreEvents.Play, PlaySource())
			assertEquals(0, remote.pauseCount.size)
			remote.player.castState(CastState.DISCONNECTED)
			remote.player.emit(CoreEvents.Play, PlaySource())
			assertTrue(remote.port.requested)
			assertEquals(1, local.pauseCount.size)
		}

	@Test
	fun hardwareKeysFollowLivePlaybackEvenWhenTheRemoteRemainsConnected() =
		runTest {
			val local = wire().player
			val remote = wire().player
			remote.castState(CastState.CONNECTED)

			fun target() = ProcessPlaybackOwner.volumeKeyTarget(local, remote)
			assertEquals(remote, target())
			local.play()
			testScheduler.runCurrent()
			assertEquals(local, target())
			assertEquals(null, ProcessPlaybackOwner.volumeKeyTarget(local, remote, otherAudioPlaying = true))
			local.stop()
			testScheduler.runCurrent()
			assertEquals(remote, target())
			remote.castState(CastState.DISCONNECTED)
			assertEquals(null, target())
		}

	@Test
	fun externalSoundAndLocalPlaybackShareOneOwner() =
		runTest {
			val local = wire()
			var externalPlaying = true
			val stopExternal = { externalPlaying = false }
			ProcessPlaybackOwner.claim(stopExternal)
			local.player.emit(CoreEvents.Play, PlaySource())
			assertEquals(false, externalPlaying)
			ProcessPlaybackOwner.claim(stopExternal)
			assertEquals(1, local.pauseCount.size)
			ProcessPlaybackOwner.release(stopExternal)
		}

	@Test
	fun playingRequestsFocus() =
		runTest {
			val wiring: Wiring = wire()

			wiring.player.emit(CoreEvents.Play, PlaySource())

			assertTrue(wiring.port.requested, "playing never asked the OS for focus")
		}

	@Test
	fun aTransientLossPausesThePlayerItself() =
		runTest {
			val wiring: Wiring = wire()
			wiring.player.emit(CoreEvents.Play, PlaySource())

			wiring.port.simulate(FocusChange.Lost(FocusLossKind.TRANSIENT))

			assertEquals(1, wiring.pauseCount.size, "the transient loss never reached the player's own pause")
		}

	@Test
	fun aGrantResumesAPauseThisPluginIssuedForTheLoss() =
		runTest {
			val wiring: Wiring = wire()
			wiring.player.emit(CoreEvents.Play, PlaySource())
			wiring.port.simulate(FocusChange.Lost(FocusLossKind.TRANSIENT))

			wiring.port.simulate(FocusChange.Gained)

			assertEquals(2, wiring.playCount.size, "the grant never resumed the pause this plugin issued")
		}

	@Test
	fun aRealUserPauseIsNeverResumedByAGrant() =
		runTest {
			val wiring: Wiring = wire()
			wiring.player.emit(CoreEvents.Play, PlaySource())
			wiring.port.simulate(FocusChange.Lost(FocusLossKind.TRANSIENT))

			// The viewer's own tap, arriving through the same event this plugin's
			// own pause fires — the tag on ActionOptions is what tells them apart.
			wiring.player.emit(CoreEvents.Pause, PlaySource(source = "user"))
			wiring.port.simulate(FocusChange.Gained)

			assertEquals(1, wiring.playCount.size, "a grant resumed a pause the viewer asked for")
		}

	@Test
	fun aDuckCapableLossReachesTheVolumeSetterRatherThanPausing() =
		runTest {
			val wiring: Wiring = wire()
			wiring.player.emit(CoreEvents.Play, PlaySource())

			wiring.port.simulate(FocusChange.Lost(FocusLossKind.TRANSIENT_CAN_DUCK))

			assertEquals(0, wiring.pauseCount.size, "a duckable loss paused the player")
			assertEquals(listOf(0.2f), wiring.duckGains)
		}

	@Test
	fun aPermanentLossAbandonsFocusRatherThanWaitingForAGrantThatWillNotCome() =
		runTest {
			val wiring: Wiring = wire()
			wiring.player.emit(CoreEvents.Play, PlaySource())

			wiring.port.simulate(FocusChange.Lost(FocusLossKind.PERMANENT))

			assertEquals(1, wiring.pauseCount.size)
			assertTrue(wiring.port.abandoned, "a permanent loss kept the focus request alive")
		}

	// sound/released-focus
	@Test
	fun aQueuedFocusGrantCannotChangeGainAfterDisposal() =
		runTest {
			val wiring = wire()
			wiring.player.emit(CoreEvents.Play, PlaySource())
			wiring.port.simulate(FocusChange.Lost(FocusLossKind.TRANSIENT_CAN_DUCK))
			assertEquals(0.2f, wiring.duckGains.last())
			val deliverGain = wiring.port.pendingGain()

			wiring.player.dispose()
			val atDisposal = wiring.duckGains.toList()
			deliverGain()

			assertEquals(atDisposal, wiring.duckGains)
		}

	// sound/stop-ducked
	@Test
	fun stoppingWhileDuckedReleasesFocusAndTheNextPlayHasFullGain() =
		runTest {
			val wiring: Wiring = wire()
			wiring.player.emit(CoreEvents.Play, PlaySource())
			wiring.port.simulate(FocusChange.Lost(FocusLossKind.TRANSIENT_CAN_DUCK))
			assertEquals(0.2f, wiring.duckGains.last())

			wiring.player.emit(CoreEvents.Stop, PlaySource())

			assertTrue(wiring.port.abandoned, "a deliberate stop left the focus request open")
			wiring.player.emit(CoreEvents.Play, PlaySource())
			val gain = wiring.duckGains.last()
			wiring.player.dispose()
			assertEquals(1f, gain)
		}

	@Test
	fun everyLossIsToldToTheEngineAndSoIsTheGrant() =
		runTest {
			val backend = FocusRecordingBackend()
			val wiring: Wiring = wire(backend)
			wiring.player.emit(CoreEvents.Play, PlaySource(source = "user"))
			backend.told.clear()

			wiring.port.simulate(FocusChange.Lost(FocusLossKind.TRANSIENT_CAN_DUCK))
			wiring.port.simulate(FocusChange.Gained)

			assertEquals(listOf(true, false), backend.told)
		}

	@Test
	fun playingDuringAShortLossDoesNotClaimTheFocusBack() =
		runTest {
			val backend = FocusRecordingBackend()
			val wiring: Wiring = wire(backend)
			wiring.player.emit(CoreEvents.Play, PlaySource(source = "user"))
			wiring.port.simulate(FocusChange.Lost(FocusLossKind.TRANSIENT))

			wiring.player.emit(CoreEvents.Play, PlaySource(source = "user"))

			assertEquals(true, backend.told.lastOrNull())
		}

	@Test
	fun playingAfterAPermanentLossAsksAgainAndTellsTheAnswer() =
		runTest {
			val backend = FocusRecordingBackend()
			val wiring: Wiring = wire(backend)
			wiring.player.emit(CoreEvents.Play, PlaySource(source = "user"))
			wiring.port.simulate(FocusChange.Lost(FocusLossKind.PERMANENT))

			wiring.player.emit(CoreEvents.Play, PlaySource(source = "user"))

			assertEquals(false, backend.told.lastOrNull())
		}

	@Test
	fun aRefusedRequestIsToldAsALoss() =
		runTest {
			val backend = FocusRecordingBackend()
			val wiring: Wiring = wire(backend, FakeAudioFocusPort(grant = FocusRequestResult.DENIED))

			wiring.player.emit(CoreEvents.Play, PlaySource(source = "user"))

			assertEquals(true, backend.told.lastOrNull())
		}

	@Test
	fun aSecondPlayerStartingPausesTheFirstThroughTheSameProcessOwnerFocusAlone() =
		runTest {
			// The scenario P21.13/P21.14 exist for: video and music are separate
			// hosts, each with its own AudioFocusPlugin and its own OS-level
			// focus grant, so the OS never tells either about the other.
			// ProcessPlaybackOwner is the one thing both share.
			val video: Wiring = wire()
			val music: Wiring = wire()

			video.player.emit(CoreEvents.Play, PlaySource())
			music.player.emit(CoreEvents.Play, PlaySource())

			assertEquals(1, video.pauseCount.size, "the second player starting never paused the first")
		}
}
