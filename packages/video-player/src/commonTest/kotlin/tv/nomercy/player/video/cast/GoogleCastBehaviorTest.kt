// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package tv.nomercy.player.video.cast

import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.plugins.cast.CAST_ANSWER_MS
import tv.nomercy.player.core.plugins.cast.CastConfig
import tv.nomercy.player.core.plugins.cast.CastCredentials
import tv.nomercy.player.core.plugins.cast.CastMediaInfo
import tv.nomercy.player.core.plugins.cast.CastPlaybackState
import tv.nomercy.player.core.plugins.cast.CastSenderEvents
import tv.nomercy.player.core.plugins.cast.GoogleCastControl
import tv.nomercy.player.core.plugins.cast.GoogleCastSession
import tv.nomercy.player.video.cast.receiver.CastSignIn
import tv.nomercy.player.video.cast.receiver.GoogleCastReceiverTransport
import tv.nomercy.player.video.cast.receiver.ReceiverCommand
import tv.nomercy.player.video.cast.receiver.ReceiverPlayback
import tv.nomercy.player.video.cast.receiver.ReceiverSession
import tv.nomercy.player.video.cast.receiver.ReceiverStateEvent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

internal class RecordingPlayback : ReceiverPlayback {
	val commands: MutableList<ReceiverCommand> = mutableListOf()
	var playable: Boolean = true

	override fun apply(command: ReceiverCommand) {
		commands += command
	}

	override fun canPlay(url: String): Boolean = playable
}

/** A phone and a television on one fake wire. */
internal class Room(
	scope: TestScope,
	val cast: FakeGoogleCast = FakeGoogleCast(),
	config: CastConfig = CastConfig(),
	signIn: CastSignIn? = null,
) {
	val playback = RecordingPlayback()
	val sender = GoogleCastSession(cast.sender, config, scope.backgroundScope)
	val receiver = GoogleCastReceiverTransport(cast.tv, scope.backgroundScope, signIn)
	val events: MutableList<CastSenderEvents> = mutableListOf()

	init {
		val session = ReceiverSession(playback)
		receiver.start(session::handle)
		receiver.onDisconnect(session::release)
		sender.observe { events += it }
	}

	fun failures(): List<String?> = events.filterIsInstance<CastSenderEvents.Failed>().map { it.reason }
}

internal val episode = CastMediaInfo(contentId = "https://media.example.com/ep-1.m3u8", contentType = "video/mp4")
internal val secondEpisode = CastMediaInfo(contentId = "https://media.example.com/ep-2.m3u8", contentType = "video/mp4")

private fun state(
	positionMs: Long,
	durationMs: Long = 60_000,
): ReceiverStateEvent =
	ReceiverStateEvent(
		playbackState = "playing",
		positionMs = positionMs,
		durationMs = durationMs,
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

class GoogleCastBehaviorTest {
	private fun TestScope.later(block: suspend () -> Unit): Deferred<Result<Unit>> =
		backgroundScope.async(UnconfinedTestDispatcher(testScheduler)) { runCatching { block() } }

	// cast-behavior 2
	@Test
	fun aLoadStartsOnTheTelevisionAtTheSecondThePhoneHadReached() =
		runTest {
			val room = Room(this)
			room.cast.join()

			room.sender.load(episode, 90.0)

			assertEquals(
				listOf<ReceiverCommand>(ReceiverCommand.Launch(episode.contentId, autoplay = true, positionMs = 90_000)),
				room.playback.commands,
			)
		}

	// cast-behavior 11
	@Test
	fun aLoadThatGetsNoAnswerEndsWithAnErrorAfterThirtySeconds() =
		runTest {
			val room = Room(this)
			room.cast.join()
			room.cast.loadAnswer = LoadAnswer.NEVER

			val load = later { room.sender.load(episode, 0.0) }
			advanceTimeBy(CAST_ANSWER_MS - 1)
			assertFalse(load.isCompleted)
			advanceTimeBy(2)
			runCurrent()

			assertTrue(load.await().isFailure)
		}

	// cast-behavior 11
	@Test
	fun anAnswerThatComesAfterTheTimeoutChangesNothing() =
		runTest {
			val room = Room(this)
			room.cast.join()
			room.cast.loadAnswer = LoadAnswer.LATE
			val load = later { room.sender.load(episode, 0.0) }
			advanceTimeBy(CAST_ANSWER_MS + 1)
			runCurrent()
			assertTrue(load.await().isFailure)
			val before: Int = room.events.size

			room.cast.answerHeldLoads()

			assertEquals(before, room.events.size)
		}

	// cast-behavior 53
	@Test
	fun theTelevisionSignsInWithTheSendersDataBeforeItPlays() =
		runTest {
			val seen: MutableList<CastCredentials> = mutableListOf()
			var playedBeforeSignIn = false
			lateinit var room: Room
			room =
				Room(
					this,
					config = CastConfig(credentials = { CastCredentials("secret-1", "bearer") }),
					signIn = { credentials, _ ->
						playedBeforeSignIn = room.playback.commands.isNotEmpty()
						seen.add(credentials)
					},
				)
			room.cast.join()

			room.sender.load(episode, 0.0)

			assertEquals(listOf(CastCredentials("secret-1", "bearer")), seen)
			assertFalse(playedBeforeSignIn)
			assertEquals(1, room.playback.commands.size)
		}

	// cast-behavior 53
	@Test
	fun aSignInThatFailsPlaysNothingAndTellsTheSender() =
		runTest {
			val room = Room(this, config = CastConfig(credentials = { CastCredentials("secret-1") }), signIn = { _, _ -> false })
			room.cast.join()

			val result = runCatching { room.sender.load(episode, 0.0) }

			assertTrue(result.isFailure)
			assertTrue(room.playback.commands.isEmpty())
			assertTrue(
				room.cast.tvSent
					.single()
					.contains("sign-in-failed"),
			)
		}

	// cast-behavior 31, cast-behavior 53
	@Test
	fun signInDataThatRanOutIsAskedForAgainAndReachesTheTelevision() =
		runTest {
			var issued = 0
			val seen: MutableList<String> = mutableListOf()
			val room =
				Room(
					this,
					config = CastConfig(credentials = { CastCredentials("secret-${++issued}") }),
					signIn = { credentials, _ -> seen.add(credentials.credentials) },
				)
			room.cast.join()
			room.sender.load(episode, 0.0)

			room.receiver.requestCredentials()
			runCurrent()

			assertEquals(listOf("secret-1", "secret-2"), seen)
		}

	// cast-behavior 53
	@Test
	fun signInDataIsNotInAnyEventOrPrintedForm() =
		runTest {
			val room =
				Room(
					this,
					config = CastConfig(credentials = { CastCredentials("secret-1") }),
					signIn = { _, _ -> false },
				)
			room.cast.join()
			runCatching { room.sender.load(episode, 0.0) }

			val printed: String = room.events.toString() + room.cast.loads + room.cast.tvSent + room.cast.launchCredentials

			assertFalse(printed.contains("secret-1"))
		}

	// cast-behavior 53
	@Test
	fun thePickerCarriesTheSignInDataSoTheAppCanStartSignedIn() =
		runTest {
			val room = Room(this, config = CastConfig(credentials = { CastCredentials("secret-1") }))

			room.sender.connect()

			assertEquals(listOf<CastCredentials?>(CastCredentials("secret-1")), room.cast.launchCredentials)
		}

	// cast-behavior 16
	@Test
	fun playPauseSeekAndStopReachTheTelevision() =
		runTest {
			val room = Room(this)
			room.cast.join()
			room.sender.load(episode, 0.0)

			room.sender.pause()
			room.sender.play()
			room.sender.seekTo(12.0)
			room.sender.stop()

			assertEquals(
				listOf(ReceiverCommand.Pause, ReceiverCommand.Play, ReceiverCommand.Seek(12_000), ReceiverCommand.Stop),
				room.playback.commands.drop(1),
			)
		}

	// cast-behavior 17
	@Test
	fun aSeekPastTheEndGoesToTheEnd() =
		runTest {
			val room = Room(this)
			room.cast.join()
			room.sender.load(episode, 0.0)
			room.receiver.broadcast(state(positionMs = 1_000, durationMs = 60_000))

			room.sender.seekTo(500.0)

			assertEquals(GoogleCastControl.Seek(60.0), room.cast.controls.last())
		}

	// cast-behavior 17
	@Test
	fun seeksDuringALoadWaitForItAndTheLastOneWins() =
		runTest {
			val room = Room(this)
			room.cast.join()
			room.cast.loadAnswer = LoadAnswer.LATE
			val load = later { room.sender.load(episode, 0.0) }

			repeat(10) { room.sender.seekTo(it.toDouble()) }
			assertTrue(room.cast.controls.isEmpty())
			runCurrent()
			room.cast.answerHeldLoads()
			load.await()

			assertEquals(listOf<GoogleCastControl>(GoogleCastControl.Seek(9.0)), room.cast.controls)
		}

	// cast-behavior 32
	@Test
	fun anOlderLoadAnsweringAfterANewerOneDoesNotFailTheNewerOne() =
		runTest {
			val room = Room(this)
			room.cast.join()
			room.cast.loadAnswer = LoadAnswer.LATE
			val first = later { room.sender.load(episode, 0.0) }
			val second = later { room.sender.load(secondEpisode, 0.0) }

			runCurrent()
			room.cast.answerHeldLoads(newestFirst = true)

			assertTrue(first.await().isSuccess)
			assertTrue(second.await().isSuccess)
		}

	// cast-behavior 32
	@Test
	fun aLoadAnsweredTwiceIsOneLoadForTheSender() =
		runTest {
			val room = Room(this)
			room.cast.join()
			room.cast.loadAnswer = LoadAnswer.TWICE

			room.sender.load(episode, 0.0)

			assertTrue(room.failures().isEmpty())
		}

	@Test
	fun whatArrivesAfterTheSessionEndedChangesNothing() =
		runTest {
			val room = Room(this)
			room.cast.join()
			room.cast.senderEvents?.onSessionEnded(null)
			val before: Int = room.events.size

			room.cast.senderEvents?.onSessionEnded(null)
			room.cast.senderEvents?.onStatus(12.0, 60.0, CastPlaybackState.PLAYING)
			room.sender.load(episode, 0.0)
			room.sender.play()

			assertEquals(before, room.events.size)
			assertTrue(room.cast.loads.isEmpty())
			assertTrue(room.cast.controls.isEmpty())
		}

	// cast-behavior 36
	@Test
	fun disconnectingTellsTheSenderOnce() =
		runTest {
			val room = Room(this)
			room.cast.join()

			room.sender.disconnect()

			assertEquals(1, room.events.count { it == CastSenderEvents.Disconnected })
			assertFalse(room.sender.isConnected())
		}

	// cast-behavior 39
	@Test
	fun aRunningSessionIsFoundAgainWithWhatItPlays() =
		runTest {
			val room = Room(this)

			room.cast.join(contentId = episode.contentId)

			assertEquals(
				listOf(CastSenderEvents.MediaChanged(episode.contentId), CastSenderEvents.Connected("Living room")),
				room.events,
			)
		}

	// cast-behavior 40
	@Test
	fun releasingBothSidesLeavesNothingListening() =
		runTest {
			val room = Room(this)
			room.cast.join()

			room.sender.release()
			room.receiver.stop()

			assertEquals(null, room.cast.senderEvents)
			assertEquals(null, room.cast.tvEvents)
		}

	// cast-behavior 15
	@Test
	fun anItemTheTelevisionCannotPlayEndsWithItsReasonOnTheSender() =
		runTest {
			val room = Room(this)
			room.cast.join()
			room.playback.playable = false

			val result = runCatching { room.sender.load(episode, 0.0) }

			assertEquals("cannot-play", result.exceptionOrNull()?.message)
		}

	// cast-behavior 41, cast-behavior 56
	@Test
	fun aMessageThisBuildDoesNotKnowChangesNothing() =
		runTest {
			val room = Room(this)
			room.cast.join()

			room.cast.sender.send(FakeGoogleCast.NAMESPACE, """{"type":"navigate","to":"/home"}""") {}
			room.cast.tv.send(null, """{"type":"token","renew":true}""")
			room.cast.sender.send(FakeGoogleCast.NAMESPACE, "not json") {}
			runCurrent()

			assertTrue(room.playback.commands.isEmpty())
			assertTrue(room.failures().isEmpty())
		}

	// cast-behavior 52, cast-behavior 55
	@Test
	fun theReceiverIdAndTheNativeAppChoiceComeFromTheAppsSettings() =
		runTest {
			val room = Room(this, config = CastConfig(receiverApplicationId = "ABCD1234", androidReceiverCompatible = true))

			assertEquals("ABCD1234", room.cast.receiverApplicationId)
			assertTrue(room.cast.androidReceiverCompatible)
		}
}
