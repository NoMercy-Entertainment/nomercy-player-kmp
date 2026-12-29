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
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.plugins.cast.CastConfig
import tv.nomercy.player.core.plugins.cast.CastCredentials
import tv.nomercy.player.core.plugins.cast.CastPlaybackState
import tv.nomercy.player.core.plugins.cast.CastSenderEvents
import tv.nomercy.player.core.plugins.cast.GoogleCastControl
import tv.nomercy.player.core.plugins.cast.GoogleCastLoad
import tv.nomercy.player.video.cast.receiver.ReceiverCommand
import tv.nomercy.player.video.cast.receiver.ReceiverOutcome
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GoogleCastLifecycleTest {
	private fun TestScope.later(block: suspend () -> Unit): Deferred<Result<Unit>> =
		backgroundScope.async(UnconfinedTestDispatcher(testScheduler)) { runCatching { block() } }

	private fun FakeGoogleCast.launched(room: Room): List<String> =
		room.playback.commands
			.filterIsInstance<ReceiverCommand.Launch>()
			.map { it.url }

	// cast-behavior 3
	@Test
	fun aSecondCastReplacesWhatPlays() =
		runTest {
			val room = Room(this)
			room.cast.join()

			room.sender.load(episode, 0.0)
			room.sender.load(secondEpisode, 0.0)

			assertEquals(listOf(episode.contentId, secondEpisode.contentId), room.cast.launched(room))
		}

	// cast-behavior 9
	@Test
	fun endingTheSessionWhileALoadRunsEndsThatLoadAtOnce() =
		runTest {
			val room = Room(this)
			room.cast.join()
			room.cast.loadAnswer = LoadAnswer.LATE
			val load = later { room.sender.load(episode, 0.0) }

			room.sender.disconnect()
			runCurrent()

			assertTrue(load.isCompleted)
			assertTrue(load.await().isSuccess)
		}

	// cast-behavior 10
	@Test
	fun aTelevisionThatIsGoneAtTheTapIsOneFailureAndNoSession() =
		runTest {
			val room = Room(this)

			room.cast.senderEvents?.onSessionFailed("device not found")

			assertEquals(listOf<String?>("device not found"), room.failures())
			assertFalse(room.sender.isConnected())
		}

	// cast-behavior 14
	@Test
	fun aCastRightAfterAStopPlaysAgain() =
		runTest {
			val room = Room(this)
			room.cast.join()
			room.sender.load(episode, 0.0)
			room.sender.stop()

			room.sender.load(episode, 30.0)

			assertEquals(listOf(episode.contentId, episode.contentId), room.cast.launched(room))
			assertTrue(room.failures().isEmpty())
		}

	// cast-behavior 18
	@Test
	fun volumeAndMuteReachTheTelevisionWithinItsRange() =
		runTest {
			val room = Room(this)
			room.cast.join()
			room.sender.load(episode, 0.0)

			room.sender.setVolume(1.5)
			room.sender.setMuted(true)

			assertEquals(
				listOf(GoogleCastControl.Volume(1.0), GoogleCastControl.Muted(true)),
				room.cast.controls,
			)
		}

	// cast-behavior 27
	@Test
	fun theViewerLeavingTheAppEndsTheCastAndTheNextOneIsTaken() =
		runTest {
			val room = Room(this)
			room.cast.join()
			room.sender.load(episode, 0.0)

			room.cast.tvEvents?.onStopped()
			room.sender.load(secondEpisode, 0.0)

			assertEquals(secondEpisode.contentId, room.cast.launched(room).last())
		}

	// cast-behavior 32
	@Test
	fun aLoadThatIsReplacedDuringSignInIsStillAnswered() =
		runTest {
			val room =
				Room(
					this,
					signIn = { credentials, _ ->
						if (credentials.credentials == "slow") awaitCancellation()
						true
					},
				)
			val answers: MutableList<Pair<String, ReceiverOutcome>> = mutableListOf()

			room.cast.tvEvents?.onLoad(load(episode.contentId, "slow")) { answers += episode.contentId to it }
			runCurrent()
			room.cast.tvEvents?.onLoad(load(secondEpisode.contentId, "quick")) { answers += secondEpisode.contentId to it }
			runCurrent()

			assertEquals(listOf(episode.contentId, secondEpisode.contentId), answers.map { it.first })
			assertTrue(answers.first().second is ReceiverOutcome.Refused)
			assertEquals(listOf(secondEpisode.contentId), room.cast.launched(room))
		}

	// cast-behavior 37
	@Test
	fun anItemThatEndsOnTheTelevisionIsReportedEndedToTheSender() =
		runTest {
			val room = Room(this)
			room.cast.join()
			room.sender.load(episode, 0.0)

			room.receiver.finished()

			assertEquals(
				listOf(CastPlaybackState.ENDED),
				room.events.filterIsInstance<CastSenderEvents.RemoteState>().map { it.state },
			)
		}

	// cast-behavior 38, cast-behavior 39
	@Test
	fun leavingWithoutAStopLetsTheTelevisionPlayOnAndTheSenderComeBack() =
		runTest {
			val room = Room(this, config = CastConfig())
			room.cast.join()
			room.sender.load(episode, 0.0)

			room.sender.disconnect(stopReceiver = false)
			assertFalse(room.playback.commands.contains(ReceiverCommand.Stop))
			room.cast.join(contentId = episode.contentId)
			room.sender.pause()

			assertEquals(ReceiverCommand.Pause, room.playback.commands.last())
		}

	@Test
	fun thePlayersOwnCastSettingsAreTheOnesTheSessionUses() =
		runTest {
			val room = Room(this)

			room.sender.configure(CastConfig(credentials = { CastCredentials("from-the-player") }), null)
			room.sender.connect()

			assertEquals(
				"from-the-player",
				room.cast.launchCredentials
					.single()
					?.credentials,
			)
		}

	@Test
	fun aReceiverAppNamedAfterDiscoveryStartedIsTheOneLookedFor() =
		runTest {
			val room = Room(this)

			room.sender.configure(CastConfig(receiverApplicationId = "LATE1234"), null)

			assertEquals("LATE1234", room.cast.receiverApplicationId)
		}

	private fun load(
		url: String,
		secret: String,
	): GoogleCastLoad = GoogleCastLoad(contentId = url, credentials = CastCredentials(secret))
}
