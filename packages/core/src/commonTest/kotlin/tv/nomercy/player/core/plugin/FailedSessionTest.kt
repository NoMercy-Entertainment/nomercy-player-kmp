// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.plugin

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.controllers.ComposedPlayer
import tv.nomercy.player.core.device.ReasonCode
import tv.nomercy.player.core.errors.CoreErrorCodes
import tv.nomercy.player.core.errors.ErrorScope
import tv.nomercy.player.core.errors.PlayerError
import tv.nomercy.player.core.errors.Severity
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.player.BufferState
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.core.ports.EngineFailure
import tv.nomercy.player.core.ports.LoadOptions
import tv.nomercy.player.core.ports.TransportPlaybackState
import tv.nomercy.player.core.ports.fakes.FakeSystemTransport
import tv.nomercy.player.testing.FakeMediaBackend
import tv.nomercy.player.testing.TestItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FailedSessionTest {
	private val backend =
		object : FakeMediaBackend() {
			override suspend fun load(
				url: String,
				opts: LoadOptions,
			) {
				loadedUrls += url
				fire(CanonicalBackendEvent.LOAD_START)
			}

			var refusesPlay = false

			override suspend fun play() {
				check(!refusesPlay) { "Playback refused" }
				fire(CanonicalBackendEvent.WAITING)
			}
		}
	private val player = ComposedPlayer(backend = backend)
	private val transport = FakeSystemTransport()
	private val first = TestItem("a", title = "First")
	private val second = TestItem("b", title = "Second")

	private suspend fun TestScope.open(): MediaSessionPlugin {
		val session = MediaSessionPlugin(PlayerTransportCommands(player, this)) { transport }
		player.setup()
		player.addPlugin(session)
		player.queue(listOf(first, second))
		player.play()
		assertEquals(TransportPlaybackState.PLAYING, transport.lastState)
		return session
	}

	private fun fail(
		code: String,
		status: Int,
	) {
		val failure = EngineFailure(code, status).apply { isFinal = true }
		backend.fire(CanonicalBackendEvent.ERROR, failure)
	}

	private fun assertStopped() {
		assertEquals(TransportPlaybackState.STOPPED, transport.lastState)
		assertEquals(BufferState.IDLE, player.stateFlow.value.bufferState)
		assertEquals(first.title, transport.lastNowPlaying?.title)
	}

	@Test
	fun missingBeforeFirstFrameStopsTheSessionAndPlayReopensTheTitle() =
		runTest {
			open()
			player.language("nl")
			val sentences = mutableListOf<String>()
			player.on(CoreEvents.ItemFailed) { sentences += player.errorText(it) }
			fail(CoreErrorCodes.MEDIA_ABSENT, 404)
			assertEquals("Dit bestand staat nu niet op de server.", sentences.single())
			assertEquals(sentences.single(), transport.playbackError)
			assertStopped()
			transport.simulateOsAction("play")
			testScheduler.runCurrent()
			assertEquals(listOf(first.url, first.url), backend.loadedUrls)
			assertNull(transport.playbackError)
			assertEquals(TransportPlaybackState.PLAYING, transport.lastState)
		}

	@Test
	fun refusedFileUpdatesThePublicSnapshotBeforeItemFailed() =
		runTest {
			open()
			val states = mutableListOf<PlayState>()
			player.on(CoreEvents.ItemFailed) { states += player.stateFlow.value.playState }
			fail(CoreErrorCodes.FORBIDDEN, 403)
			assertEquals(listOf(PlayState.PAUSED), states)
			assertStopped()
		}

	@Test
	fun fatalReportStopsTheSession() =
		runTest {
			open()
			player.report(PlayerError(CoreErrorCodes.LOAD_FAILED, scope = ErrorScope.core(), severity = Severity.FATAL))
			assertStopped()
			assertEquals(PlayState.ERROR, player.stateFlow.value.playState)
			assertEquals(1, backend.stopCount)
		}

	private suspend fun TestScope.codecFailure(reason: ReasonCode) {
		open()
		backend.fire(CanonicalBackendEvent.PLAYING)
		val late = mutableListOf<String>()
		player.on(CoreEvents.Time) { late += "time" }
		player.on(CoreEvents.Ended) { late += "ended" }
		val failure = EngineFailure(CoreErrorCodes.CODEC_UNSUPPORTED, 0, reason)
		backend.fire(CanonicalBackendEvent.ERROR, failure)
		backend.fire(CanonicalBackendEvent.WAITING)
		backend.fire(CanonicalBackendEvent.PLAYING)
		backend.fire(CanonicalBackendEvent.TIME_UPDATE)
		backend.fire(CanonicalBackendEvent.ENDED)
		testScheduler.runCurrent()
		assertEquals(emptyList(), late)
		assertEquals(1, backend.stopCount)
		assertEquals(first.id, player.item()?.id)
		assertEquals(PlayState.PAUSED, player.stateFlow.value.playState)
		assertTrue(transport.playbackError.orEmpty().isNotBlank())
		assertStopped()
		player.next()
		assertNull(transport.playbackError)
		assertEquals(second.title, transport.lastNowPlaying?.title)
		assertEquals(TransportPlaybackState.PLAYING, transport.lastState)
	}

	@Test
	fun unsupportedVideoCannotAdvanceTheQueue() = runTest { codecFailure(ReasonCode.VIDEO_CODEC_MISSING) }

	@Test
	fun unsupportedSoundCannotAdvanceTheQueue() = runTest { codecFailure(ReasonCode.SOUND_CODEC_MISSING) }

	@Test
	fun returningServerRestoresTheSessionOnceTheEnginePlays() =
		runTest {
			open()
			backend.fire(CanonicalBackendEvent.PLAYING)
			val failure = EngineFailure(CoreErrorCodes.STREAM_SERVER_ERROR, 500, ReasonCode.SERVER_ERROR)
			backend.fire(CanonicalBackendEvent.ERROR, failure)
			assertStopped()
			assertTrue(transport.playbackError.orEmpty().isNotBlank())
			backend.fire(CanonicalBackendEvent.WAITING)
			assertStopped()
			backend.fire(CanonicalBackendEvent.PLAYING)
			assertEquals(TransportPlaybackState.PLAYING, transport.lastState)
			assertNull(transport.playbackError)
			assertEquals(listOf(first.url), backend.loadedUrls)
		}

	@Test
	fun endingStopsTheClockAndKeepsTheTitle() =
		runTest {
			open()
			backend.fire(CanonicalBackendEvent.ENDED)
			assertStopped()
		}

	@Test
	fun emptyQueueStopsTheClockAndClearsTheTitle() =
		runTest {
			open()
			player.queue(emptyList())
			assertEquals(TransportPlaybackState.STOPPED, transport.lastState)
			assertTrue(transport.nowPlayingCleared)
			assertEquals(PlayState.STOPPED, player.playState())
			assertEquals(BufferState.IDLE, player.bufferState())
			assertEquals(1, backend.stopCount)
		}

	@Test
	fun clearingAFailedQueueCannotReopenTheRemovedTitle() =
		runTest {
			open()
			fail(CoreErrorCodes.MEDIA_ABSENT, 404)
			player.queueClear()
			assertNull(transport.playbackError)
			transport.simulateOsAction("play")
			testScheduler.runCurrent()
			assertEquals(listOf(first.url), backend.loadedUrls)
			assertEquals(TransportPlaybackState.STOPPED, transport.lastState)
		}

	@Test
	fun refusedPlayAfterFailureLeavesTheSessionStopped() =
		runTest {
			open()
			fail(CoreErrorCodes.MEDIA_ABSENT, 404)
			player.on(CoreEvents.BeforePlay) { it.preventDefault() }
			player.pause()
			player.play()
			assertStopped()
			assertTrue(transport.playbackError.orEmpty().isNotBlank())
			assertEquals(listOf(first.url), backend.loadedUrls)
		}

	@Test
	fun aDirectFailureStopsTheSessionAndTheMediaKeyReopensTheStream() =
		runTest {
			open()
			val stream = TestItem("stream", title = "Live")
			player.load(stream)
			fail(CoreErrorCodes.MEDIA_ABSENT, 404)
			assertEquals(TransportPlaybackState.STOPPED, transport.lastState)
			assertTrue(transport.playbackError.orEmpty().isNotBlank())
			assertEquals(stream.title, transport.lastNowPlaying?.title)

			transport.simulateOsAction("play")
			testScheduler.runCurrent()
			assertEquals(listOf(stream.url, stream.url), backend.loadedUrls.takeLast(2))
			assertEquals(TransportPlaybackState.PLAYING, transport.lastState)
		}

	@Test
	fun aRefusedQueueAutoplayWithdrawsThePendingSessionPlay() =
		runTest {
			open()
			player.on(CoreEvents.BeforePlay) { it.preventDefault() }
			player.item(second.id)

			assertEquals(TransportPlaybackState.PAUSED, transport.lastState)
			assertEquals(second.title, transport.lastNowPlaying?.title)
		}

	@Test
	fun togglePausesAfterThePlayRequestBeforeTheFirstFrame() =
		runTest {
			open()
			player.togglePlayback()
			assertEquals(TransportPlaybackState.PAUSED, transport.lastState)
			assertEquals(PlayState.PAUSED, player.stateFlow.value.playState)
		}

	@Test
	fun pauseDuringOpeningStopsTheSystemClockAndStopClearsTheTitle() =
		runTest {
			val session = open()
			player.pause()
			assertEquals(TransportPlaybackState.PAUSED, transport.lastState)
			assertEquals(BufferState.LOADING, player.bufferState())
			player.stop()
			assertEquals(TransportPlaybackState.STOPPED, transport.lastState)
			assertEquals(BufferState.IDLE, player.stateFlow.value.bufferState)
			assertTrue(transport.cleared)
			assertNull(player.item())
			assertNull(session.metadata())
		}

	@Test
	fun anEngineRefusingTheRetryLeavesTheReopenedTitlePaused() =
		runTest {
			open()
			backend.fire(CanonicalBackendEvent.PLAYING)
			fail(CoreErrorCodes.MEDIA_ABSENT, 404)
			assertStopped()
			backend.refusesPlay = true
			assertFailsWith<IllegalStateException> { player.play() }
			assertEquals(listOf(first.url, first.url), backend.loadedUrls)
			assertEquals(TransportPlaybackState.PAUSED, transport.lastState)
			assertEquals(PlayState.PAUSED, player.stateFlow.value.playState)
			assertNull(transport.playbackError)
		}
}
