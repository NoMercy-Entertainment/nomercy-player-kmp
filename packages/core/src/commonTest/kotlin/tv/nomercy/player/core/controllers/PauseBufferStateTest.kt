// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.player.BufferState
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.testing.FakeMediaBackend
import tv.nomercy.player.testing.TestItem
import kotlin.test.Test
import kotlin.test.assertEquals

class PauseBufferStateTest {
	// Resume requests playback. Only the test can supply more data.
	private val backend: FakeMediaBackend =
		object : FakeMediaBackend() {
			override suspend fun play() = fire(CanonicalBackendEvent.PLAY)
		}
	private val player: ComposedPlayer = ComposedPlayer(backend = backend)

	private suspend fun open() {
		player.queue(listOf(TestItem("a")))
		player.setup()
		player.play()
	}

	private suspend fun runDry() {
		open()
		backend.fire(CanonicalBackendEvent.PLAYING)
		backend.fire(CanonicalBackendEvent.FIRST_FRAME_RENDERED)
		backend.fire(CanonicalBackendEvent.WAITING)
		assertState(PlayState.PLAYING, BufferState.STALLED)
	}

	private fun readState(): List<Pair<PlayState, BufferState>> {
		val snapshot = player.stateFlow.value
		return listOf(player.playState() to player.bufferState(), snapshot.playState to snapshot.bufferState)
	}

	private fun assertState(
		play: PlayState,
		buffer: BufferState,
		actual: List<Pair<PlayState, BufferState>> = readState(),
	) {
		assertEquals(listOf(play to buffer, play to buffer), actual)
	}

	private suspend fun checkPause(pause: suspend () -> Unit) {
		val states = mutableListOf<Pair<PlayState, BufferState>>()
		player.on(CoreEvents.Pause) { states += readState() }
		pause()
		assertState(PlayState.PAUSED, BufferState.IDLE, states)
		assertState(PlayState.PAUSED, BufferState.IDLE)
		player.play()
		assertState(PlayState.PLAYING, BufferState.STALLED)
		backend.currentTimeValue = 1.0
		backend.fire(CanonicalBackendEvent.TIME_UPDATE)
		assertState(PlayState.PLAYING, BufferState.IDLE)
	}

	@Test
	fun pauseWhileStarvedClearsWaitingUntilPlaybackResumes() =
		runTest {
			runDry()
			checkPause { player.pause() }
		}

	@Test
	fun enginePauseHidesTheStallUntilResume() =
		runTest {
			runDry()
			checkPause { backend.fire(CanonicalBackendEvent.PAUSE) }
		}

	@Test
	fun onlyAnAcceptedPauseHidesTheStall() =
		runTest {
			runDry()
			val refusal = player.on(CoreEvents.BeforePause) { it.preventDefault() }
			player.pause()
			refusal.dispose()
			assertState(PlayState.PLAYING, BufferState.STALLED)
			assertEquals(0, backend.pauseCount)
			checkPause { player.pause() }
		}

	@Test
	fun dataArrivingDuringPauseClearsTheStallBeforeResume() =
		runTest {
			runDry()
			player.pause()
			assertState(PlayState.PAUSED, BufferState.IDLE)
			player.play()
			assertState(PlayState.PLAYING, BufferState.STALLED)
			player.pause()
			backend.fire(CanonicalBackendEvent.CAN_PLAY)
			player.play()
			assertState(PlayState.PLAYING, BufferState.IDLE)
		}

	@Test
	fun pausingWhileOpeningKeepsLoadingUntilReady() =
		runTest {
			open()
			backend.fire(CanonicalBackendEvent.LOAD_START)
			player.pause()
			assertState(PlayState.PAUSED, BufferState.LOADING)
			backend.fire(CanonicalBackendEvent.CAN_PLAY)
			assertState(PlayState.PAUSED, BufferState.IDLE)
		}
}
