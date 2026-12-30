// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.device.Part
import tv.nomercy.player.core.device.ReasonCode
import tv.nomercy.player.core.errors.ErrorFacts
import tv.nomercy.player.core.errors.FailedSource
import tv.nomercy.player.core.errors.PlatformAnswer
import tv.nomercy.player.core.errors.facts
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.PlayerErrorEvent
import tv.nomercy.player.core.events.StreamManifestLoadedPayload
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.core.plugin.MediaSessionPlugin
import tv.nomercy.player.core.plugin.PlayerTransportCommands
import tv.nomercy.player.core.plugins.audio.audioFocusPlugin
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.core.ports.EngineFailure
import tv.nomercy.player.core.ports.PlaybackErrorSink
import tv.nomercy.player.core.ports.SystemTransport
import tv.nomercy.player.core.ports.TransportPlaybackState
import tv.nomercy.player.core.ports.fakes.FakeAudioFocusPort
import tv.nomercy.player.core.ports.fakes.FakeSystemTransport
import tv.nomercy.player.core.report.playbackReport
import tv.nomercy.player.testing.FakeMediaBackend
import tv.nomercy.player.testing.TestItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LineRecoveryTest {
	private val backend = FakeMediaBackend()
	private val title = TestItem("film", "https://example.com/film.m3u8", title = "Blue Lake")

	private suspend fun TestScope.open(): ComposedPlayer {
		val player = ComposedPlayer(backend, scope = backgroundScope)
		player.queue(listOf(title))
		player.setup()
		return player
	}

	private fun TestScope.loseConnection(player: ComposedPlayer) {
		player.context.emit(CoreEvents.NetworkOffline, Unit)
		val outage = EngineFailure(STALLED_CODE, 0, ReasonCode.NETWORK_UNREACHABLE).apply { isFinal = true }
		backend.fire(CanonicalBackendEvent.ERROR, outage)
		testScheduler.runCurrent()
	}

	// system-setup/state-loading-and-error
	@Test
	fun theStateReportsLoadingThenErrorWhenOpeningFails() =
		runTest {
			val player = open()
			backend.fire(CanonicalBackendEvent.LOAD_START)
			val loading = player.playState()
			val failure = EngineFailure("media/decode-fatal-all", 0).apply { isFinal = true }
			backend.fire(CanonicalBackendEvent.ERROR, failure)
			testScheduler.runCurrent()

			assertEquals(listOf(PlayState.LOADING, PlayState.ERROR), listOf(loading, player.playState()))
		}

	// line-start/stall-not-recorded
	@Test
	fun repeatedWaitsCountOnceUntilPlaybackResumes() =
		runTest {
			val player = open()
			player.play()
			backend.fire(CanonicalBackendEvent.FIRST_FRAME_RENDERED)
			repeat(2) {
				backend.fire(CanonicalBackendEvent.WAITING)
				backend.fire(CanonicalBackendEvent.WAITING)
				backend.fire(CanonicalBackendEvent.PLAYING)
			}

			assertEquals(2.0, player.playbackReport().metrics.bufferingEvents)
		}

	// picture/native-hls-events
	@Test
	fun metadataAnnouncesDurationBeforeTheManifestAndPlayingState() =
		runTest {
			val player = open()
			val order = mutableListOf<String>()
			player.on(CoreEvents.Duration) { order += "duration $it" }
			player.on(CoreEvents.BackendLoaded) { order += "metadata" }
			player.on(CoreEvents.StreamManifestLoaded) { order += it.url }
			player.on(CoreEvents.Playing) { order += player.playState().token }

			backend.fire(CanonicalBackendEvent.LOAD_START)
			backend.durationValue = 90.0
			backend.fire(CanonicalBackendEvent.LOADED_METADATA)
			backend.fire(CanonicalBackendEvent.MANIFEST_LOADED, StreamManifestLoadedPayload(title.url))
			backend.fire(CanonicalBackendEvent.CAN_PLAY)
			backend.fire(CanonicalBackendEvent.PLAY)
			backend.fire(CanonicalBackendEvent.PLAYING)

			assertEquals(listOf("duration 90.0", "metadata", title.url, "playing"), order)
		}

	// picture/video-fetch-fails-is-error
	@Test
	fun advancingAudioDoesNotHideAFailedVideoDownload() =
		runTest {
			val player = open()
			val errors = mutableListOf<PlayerErrorEvent>()
			player.on(CoreEvents.Error) { errors += it }
			player.play()
			backend.currentTimeValue = 8.0
			backend.fire(CanonicalBackendEvent.TIME_UPDATE)
			val failure =
				EngineFailure("ERROR_CODE_IO_BAD_HTTP_STATUS", 503, ReasonCode.SERVER_ERROR).apply {
					part = Part.LINE
					facts =
						ErrorFacts(
							part = Part.LINE,
							source = FailedSource(mimeType = "video/avc", height = 720),
							platform = PlatformAnswer(code, httpStatus = httpStatus),
						)
					isFinal = true
				}
			backend.fire(CanonicalBackendEvent.ERROR, failure)
			backend.currentTimeValue = 9.0
			backend.fire(CanonicalBackendEvent.TIME_UPDATE)
			testScheduler.runCurrent()

			val error = errors.single()
			assertEquals(ReasonCode.SERVER_ERROR, error.reason)
			assertEquals(Part.LINE.id, error.context["part"])
			assertEquals("video/avc", error.facts?.source?.mimeType)
			assertEquals(503, error.facts?.platform?.httpStatus)
		}

	// system-setup/diagnostics-lines-complete
	@Test
	fun theSessionReportNamesTheRequestedTitleOnEveryPlaybackLine() =
		runTest {
			val player = open()
			player.play()
			player.pause()
			val events = player.playbackReport().events
			val name = requireNotNull(title.title)
			val playback = events.filter { it.contains(Regex("""\b(play|playing|pause)\b""", RegexOption.IGNORE_CASE)) }

			assertTrue(events.any { it.contains("request", ignoreCase = true) && name in it }, events.toString())
			assertTrue(playback.size >= 2, events.toString())
			assertTrue(playback.all { name in it }, playback.toString())
		}

	// system-setup/reconnect-resumes-on-bus
	// events-and-options/error-cleared
	@Test
	fun reconnectAnnouncesPlayAgainAndClearsTheReportedSessionError() =
		runTest {
			val player = open()
			val system = FakeSystemTransport()
			val errors = mutableListOf<String?>()
			val listener =
				object : SystemTransport by system, PlaybackErrorSink {
					override var playbackError: String?
						get() = system.playbackError
						set(value) {
							system.playbackError = value
							errors += value
						}
				}
			player.addPlugin(MediaSessionPlugin(PlayerTransportCommands(player, this)) { listener })
			player.play()
			backend.fire(CanonicalBackendEvent.CAN_PLAY)
			val changes = mutableListOf<PlayState>()
			val requests = mutableListOf<Unit>()
			player.on(CoreEvents.BeforePlay) { requests += Unit }
			player.on(CoreEvents.Play) { changes += player.playState() }
			loseConnection(player)
			assertEquals(TransportPlaybackState.STOPPED, system.lastState)
			assertTrue(errors.last().orEmpty().isNotBlank())
			errors.clear()

			player.context.emit(CoreEvents.NetworkOnline, Unit)
			testScheduler.runCurrent()

			assertEquals(listOf(Unit), requests, "Connect listens to BeforePlay")
			assertEquals(listOf(PlayState.PLAYING), changes)
			assertEquals(TransportPlaybackState.PLAYING, system.lastState)
			assertTrue(null in errors)
			assertEquals(null, system.playbackError)
		}

	// system-setup/server-drop-recovers
	@Test
	fun aRestoredNetworkReclaimsFocusAndReopensTheTitleWhereItStopped() =
		runTest {
			val player = open()
			val focus = FakeAudioFocusPort()
			player.addPlugin(audioFocusPlugin(player, backgroundScope, duck = {}, openPort = { focus }))
			val reasons = mutableListOf<ReasonCode?>()
			player.on(CoreEvents.Error) { reasons += it.reason }
			player.play()
			backend.currentTimeValue = 37.5
			backend.fire(CanonicalBackendEvent.TIME_UPDATE)
			loseConnection(player)
			assertTrue(focus.requested)
			focus.abandon()
			backend.currentTimeValue = 0.0

			player.context.emit(CoreEvents.NetworkOnline, Unit)
			testScheduler.runCurrent()

			assertEquals(listOf<ReasonCode?>(ReasonCode.NETWORK_UNREACHABLE), reasons)
			assertEquals(listOf(title.url, title.url), backend.loadedUrls)
			assertEquals(37_500L, backend.loadedOptions.last().startPositionMs)
			assertFalse(focus.abandoned)
			assertEquals(PlayState.PLAYING, player.playState())
		}
}
