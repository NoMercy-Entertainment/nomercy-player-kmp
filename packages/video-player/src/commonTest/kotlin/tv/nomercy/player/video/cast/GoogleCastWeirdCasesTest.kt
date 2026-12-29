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
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.plugins.cast.CAST_ANSWER_MS
import tv.nomercy.player.core.plugins.cast.CastConfig
import tv.nomercy.player.core.plugins.cast.CastCredentials
import tv.nomercy.player.core.plugins.cast.CastPlaybackState
import tv.nomercy.player.core.plugins.cast.CastSenderEvents
import tv.nomercy.player.core.plugins.cast.DEFAULT_CAST_RECEIVER_APP_ID
import tv.nomercy.player.core.plugins.cast.GoogleCastLoad
import tv.nomercy.player.core.plugins.cast.GoogleCastSession
import tv.nomercy.player.video.cast.receiver.ReceiverStateEvent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The odd things a cast meets: slow, silent, gone, oversized. */
class GoogleCastWeirdCasesTest {
	// cast-behavior 1
	@Test
	fun aTelevisionAppThatStartsColdGetsOneLoadAndNoError() =
		runTest {
			val room = Room(this)
			room.cast.join()
			room.cast.loadAnswer = LoadAnswer.LATE
			val load =
				backgroundScope.async(UnconfinedTestDispatcher(testScheduler)) {
					runCatching { room.sender.load(episode, 0.0) }
				}

			advanceTimeBy(COLD_START_MS)
			room.cast.answerHeldLoads()
			runCurrent()

			assertTrue(load.await().isSuccess)
			assertEquals(1, room.cast.loads.size)
			assertTrue(room.failures().isEmpty())
		}

	// cast-behavior 7
	@Test
	fun aTelevisionThatTakesLongToWakeStillConnects() =
		runTest {
			val room = Room(this)

			room.cast.senderEvents?.onSessionStarting()
			advanceTimeBy(COLD_START_MS)
			room.cast.join()
			advanceTimeBy(CAST_ANSWER_MS)
			runCurrent()

			assertTrue(room.sender.isConnected())
			assertTrue(room.failures().isEmpty())
		}

	// cast-behavior 9
	@Test
	fun aPickerClosedWithoutAChoiceLeavesNothingBehind() =
		runTest {
			val room = Room(this)

			room.sender.connect()
			advanceTimeBy(CAST_ANSWER_MS * 2)
			runCurrent()

			assertFalse(room.sender.isConnected())
			assertTrue(room.events.none { it is CastSenderEvents.Failed || it is CastSenderEvents.Connected })
		}

	// cast-behavior 16
	@Test
	fun aPauseMadeWithTheTelevisionsRemoteReachesTheSender() =
		runTest {
			val room = Room(this)
			room.cast.join()
			room.sender.load(episode, 0.0)

			room.receiver.broadcast(state("paused", positionMs = 12_000))

			assertEquals(
				CastSenderEvents.RemoteState(12.0, CastPlaybackState.PAUSED),
				room.events.last(),
			)
		}

	// cast-behavior 22
	@Test
	fun theSendersPlaceIsTheTelevisionsAndNeverAClocks() =
		runTest {
			val room = Room(this)
			room.cast.join()
			room.sender.load(episode, 0.0)
			room.receiver.broadcast(state("playing", positionMs = 30_000))
			val before: Int = room.events.size

			advanceTimeBy(ONE_HOUR_MS)
			runCurrent()

			assertEquals(before, room.events.size)
			assertEquals(CastSenderEvents.RemoteState(30.0, CastPlaybackState.PLAYING), room.events.last())
		}

	// cast-behavior 26, cast-behavior 29
	@Test
	fun aSenderThatLostTheTelevisionTakesItBackWithoutLoadingAgain() =
		runTest {
			val room = Room(this)
			room.cast.join()
			room.sender.load(episode, 0.0)

			room.cast.senderEvents?.onSessionEnded("cast-session-lost-2005")
			room.cast.join(contentId = episode.contentId)

			assertTrue(room.sender.isConnected())
			assertEquals(1, room.cast.loads.size)
		}

	// cast-behavior 33, cast-behavior 39
	@Test
	fun anAppThatWasKilledFindsTheRunningCastAndDoesNotRestartIt() =
		runTest {
			val room = Room(this)
			room.cast.join()
			room.sender.load(episode, 0.0)
			room.sender.release()
			val again = GoogleCastSession(room.cast.sender, CastConfig(), backgroundScope)
			val events: MutableList<CastSenderEvents> = mutableListOf()
			again.observe { events += it }

			room.cast.join(contentId = episode.contentId)

			assertEquals(CastSenderEvents.MediaChanged(episode.contentId), events.first())
			assertTrue(again.isConnected())
			assertEquals(1, room.cast.loads.size)
		}

	// cast-behavior 31
	@Test
	fun signInDataThatRanOutOverAPausedNightIsAskedForAgain() =
		runTest {
			var asked = 0
			val room = Room(this, config = CastConfig(credentials = { CastCredentials("data-${++asked}") }))
			room.cast.join()
			room.sender.load(episode, 0.0)
			room.sender.pause()

			advanceTimeBy(ONE_HOUR_MS * 12)
			room.receiver.requestCredentials()
			runCurrent()

			assertTrue(
				room.cast.senderSent
					.last()
					.second
					.contains("data-2"),
			)
		}

	// cast-behavior 32
	@Test
	fun emptyAndVeryLargeMessagesChangeNothingOnEitherSide() =
		runTest {
			val room = Room(this)
			room.cast.join()
			room.sender.load(episode, 0.0)
			val commands: Int = room.playback.commands.size
			val events: Int = room.events.size
			val large: String = "x".repeat(LARGE_MESSAGE)

			for (message in listOf("", "{}", large, "{\"type\":\"$large\"}")) {
				room.cast.tvEvents?.onMessage("sender-1", message)
				room.cast.senderEvents?.onMessage(FakeGoogleCast.NAMESPACE, message)
			}
			runCurrent()

			assertEquals(commands, room.playback.commands.size)
			assertEquals(events, room.events.size)
		}

	// cast-behavior 40
	@Test
	fun releasingWhileAStartRunsLeavesNoTimerBehind() =
		runTest {
			val room = Room(this)
			room.cast.senderEvents?.onSessionStarting()

			room.sender.release()
			advanceTimeBy(CAST_ANSWER_MS * 2)
			runCurrent()

			assertTrue(room.events.isEmpty())
		}

	// cast-behavior 54
	@Test
	fun anotherAppsChannelIsNotHeard() =
		runTest {
			val room = Room(this)
			room.cast.join()
			val events: Int = room.events.size

			room.cast.senderEvents?.onMessage("urn:x-cast:com.example.other", "{\"type\":\"credentials-request\"}")
			runCurrent()

			assertEquals(events, room.events.size)
			assertTrue(room.cast.senderSent.isEmpty())
		}

	// cast-behavior 55
	@Test
	fun withNothingSetTheDefaultReceiverGetsAPlainAddress() =
		runTest {
			val room = Room(this)
			room.cast.join()

			room.sender.load(episode, 0.0)

			val load: GoogleCastLoad = room.cast.loads.single()
			assertEquals(DEFAULT_CAST_RECEIVER_APP_ID, room.cast.receiverApplicationId)
			assertEquals(episode.contentId, load.contentId)
			assertNull(load.customData)
			assertNull(load.title)
			assertNull(load.credentials)
			assertTrue(load.images.isEmpty())
		}

	private fun state(
		playback: String,
		positionMs: Long,
	): ReceiverStateEvent =
		ReceiverStateEvent(
			playbackState = playback,
			positionMs = positionMs,
			durationMs = 60_000,
			itemId = null,
			itemTitle = null,
			audioTrackId = null,
			subtitleTrackId = null,
			qualityLabel = "auto",
			volumeLevel = 100,
			muted = false,
			playlistLength = 1,
			playlistActiveIndex = 0,
		)

	private companion object {
		const val COLD_START_MS: Long = 20_000
		const val ONE_HOUR_MS: Long = 3_600_000
		const val LARGE_MESSAGE: Int = 200_000
	}
}
