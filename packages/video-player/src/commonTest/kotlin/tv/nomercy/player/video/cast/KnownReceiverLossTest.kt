// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package tv.nomercy.player.video.cast

import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.drm.DrmCapability
import tv.nomercy.player.core.drm.DrmConfig
import tv.nomercy.player.core.drm.DrmPlugin
import tv.nomercy.player.core.drm.DrmScheme
import tv.nomercy.player.core.plugins.cast.CastErrorCodes
import tv.nomercy.player.core.plugins.cast.CastException
import tv.nomercy.player.core.plugins.cast.CastPlaybackState
import tv.nomercy.player.core.plugins.cast.CastReceiverSettings
import tv.nomercy.player.core.plugins.cast.CastSenderEventKeys
import tv.nomercy.player.core.plugins.cast.CastSenderEvents
import tv.nomercy.player.core.plugins.cast.DEFAULT_CAST_RECEIVER_APP_ID
import tv.nomercy.player.core.plugins.cast.GoogleCastControl
import tv.nomercy.player.testing.FakeVideoBackend
import tv.nomercy.player.video.NMVideoPlayer
import tv.nomercy.player.video.VideoItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class KnownReceiverLossTest {
	// casting/disconnect-pending
	@Test
	fun losingTheReceiverFailsAnOutstandingLoadImmediately() =
		runTest {
			val room = Room(this)
			room.cast.join()
			room.cast.loadAnswer = LoadAnswer.NEVER
			val load =
				async {
					try {
						room.sender.load(episode, 0.0)
						null
					} catch (failure: CastException) {
						failure.code
					}
				}
			runCurrent()
			val sent = room.cast.loads.single()
			assertEquals(episode.contentId, sent.contentId)
			assertTrue(load.isActive)

			requireNotNull(room.cast.senderEvents).onSessionEnded("route lost")
			runCurrent()

			assertTrue(load.isCompleted)
			assertEquals(CastErrorCodes.SESSION_LOST, load.await())
		}

	// casting/new-session
	@Test
	fun anOldLoadAndQueuedSeekCannotReplaceTheNextReceiversState() =
		runTest {
			val room = Room(this)
			room.cast.join()
			room.cast.loadAnswer = LoadAnswer.LATE
			val old = async { room.sender.load(episode, 0.0) }
			runCurrent()
			room.sender.seekTo(80.0)
			assertTrue(old.isActive)
			assertTrue(room.cast.controls.isEmpty())

			val events = requireNotNull(room.cast.senderEvents)
			events.onSessionEnded(null)
			room.cast.deviceName = "Second screen"
			room.cast.join()
			events.onStatus(12.0, 60.0, CastPlaybackState.PAUSED)
			room.cast.answerHeldLoads()
			runCurrent()
			room.sender.seekTo(16.0)

			assertEquals("Second screen", room.sender.deviceName())
			assertEquals(CastSenderEvents.RemoteState(12.0, CastPlaybackState.PAUSED), room.events.last())
			assertEquals(listOf<GoogleCastControl>(GoogleCastControl.Seek(16.0)), room.cast.controls)
		}

	private suspend fun TestScope.localPlayer(): NMVideoPlayer {
		val backend = FakeVideoBackend()
		return NMVideoPlayer(backend, backend, scope = backgroundScope).also { it.setup() }
	}

	private suspend fun TestScope.join(
		room: Room,
		player: NMVideoPlayer,
		url: String,
	) {
		player.queue(listOf(VideoItem("film", url)))
		player.play()
		player.addPlugin(CastSenderPlugin(player, backgroundScope, room.sender))
		runCurrent()
		room.cast.join()
		runCurrent()
	}

	// casting/protected-receiver
	@Test
	fun aDefaultReceiverWithoutLicenseSupportGetsNoProtectedFilm() =
		runTest {
			val room = Room(this)
			val player = localPlayer()
			val config = DrmConfig(DrmScheme.WIDEVINE, licenseUrl = "https://example.com/license")
			val engine =
				object : DrmCapability {
					override fun supports(scheme: DrmScheme): Boolean = scheme == config.scheme
				}
			player.addPlugin(DrmPlugin(config, engine))
			join(room, player, "https://example.com/protected.mpd")

			assertEquals(DEFAULT_CAST_RECEIVER_APP_ID, room.cast.receiverApplicationId)
			assertEquals(emptyList(), room.cast.loads)
		}

	// casting/paused-rate
	@Test
	fun pausingTheReceiverPreservesTheLastPlaybackSpeed() =
		runTest {
			val room = Room(this)
			val player = localPlayer()
			join(room, player, episode.contentId)
			val events = requireNotNull(room.cast.senderEvents)
			events.onSettings(CastReceiverSettings(playbackRate = 1.0))
			events.onSettings(CastReceiverSettings(playbackRate = 1.5))
			runCurrent()
			assertEquals(1.5, player.playbackRate())

			events.onStatus(24.0, 60.0, CastPlaybackState.PAUSED)
			events.onSettings(CastReceiverSettings(playbackRate = 0.0))
			runCurrent()
			assertEquals(1.5, player.playbackRate())
		}

	// casting/unsubscribe
	@Test
	fun aDisposedSenderStopsReportingAvailableScreens() =
		runTest {
			val room = Room(this)
			val player = localPlayer()
			val sender = CastSenderPlugin(player, backgroundScope, room.sender)
			val reports = mutableListOf<Boolean>()
			player.on(CastSenderEventKeys.AvailabilityOnPlayer) { reports += it.available }
			player.addPlugin(sender)
			runCurrent()
			val discovery = requireNotNull(room.cast.senderEvents)
			discovery.onAvailability(true)
			runCurrent()
			player.removePlugin(sender)
			discovery.onAvailability(false)
			runCurrent()

			assertEquals(listOf(true), reports)
			assertEquals(CastSenderEvents.Availability(false), room.events.last())
		}
}
