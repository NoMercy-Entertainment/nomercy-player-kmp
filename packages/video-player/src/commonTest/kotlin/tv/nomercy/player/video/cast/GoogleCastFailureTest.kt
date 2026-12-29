// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package tv.nomercy.player.video.cast

import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.errors.CoreErrorCodes
import tv.nomercy.player.core.plugins.cast.CAST_ANSWER_MS
import tv.nomercy.player.core.plugins.cast.CastConfig
import tv.nomercy.player.core.plugins.cast.CastErrorCodes
import tv.nomercy.player.core.plugins.cast.CastException
import tv.nomercy.player.core.plugins.cast.CastSenderEvents
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Every way a cast can fail for a person ends with a code and a reason. */
class GoogleCastFailureTest {
	// cast-behavior 11
	@Test
	fun aDeviceWithoutTheCastSdkSaysSo() =
		runTest {
			val room = Room(this)

			room.cast.senderEvents?.onUnsupported("cast-sdk-unavailable")

			assertEquals(listOf(CastErrorCodes.DISCOVERY_FAILED to "cast-sdk-unavailable"), room.codes())
			assertTrue(room.events.any { it is CastSenderEvents.Unsupported })
		}

	// cast-behavior 11
	@Test
	fun aStartTheSdkRefusesIsTold() =
		runTest {
			val room = Room(this)

			room.cast.senderEvents?.onSessionStarting()
			room.cast.senderEvents?.onSessionFailed("cast-start-failed-7")
			advanceTimeBy(CAST_ANSWER_MS * 2)
			runCurrent()

			assertEquals(listOf(CastErrorCodes.LAUNCH_FAILED to "cast-start-failed-7"), room.codes())
		}

	// cast-behavior 11
	@Test
	fun aStartNobodyAnswersEndsInATimeoutToldOnce() =
		runTest {
			val room = Room(this)

			room.cast.senderEvents?.onSessionStarting()
			advanceTimeBy(CAST_ANSWER_MS + 1)
			runCurrent()
			room.cast.senderEvents?.onSessionFailed("cast-start-failed-15")
			room.cast.senderEvents?.onSessionEnded("cast-session-lost-15")

			assertEquals(listOf(CastErrorCodes.LAUNCH_TIMEOUT to "cast-start-timeout"), room.codes())
		}

	@Test
	fun aStartThatIsAnsweredNeverTimesOut() =
		runTest {
			val room = Room(this)

			room.cast.senderEvents?.onSessionStarting()
			room.cast.join()
			advanceTimeBy(CAST_ANSWER_MS * 2)
			runCurrent()

			assertTrue(room.codes().isEmpty())
		}

	// cast-behavior 16
	@Test
	fun aCommandTheTelevisionRefusesIsTold() =
		runTest {
			val room = Room(this)
			room.cast.join()
			room.cast.refusal = "cast-play-failed-2100"

			room.sender.play()

			assertEquals(listOf(CastErrorCodes.REFUSED to "cast-play-failed-2100"), room.codes())
		}

	// cast-behavior 32
	@Test
	fun aMessageTheSdkCannotSendIsTold() =
		runTest {
			val room = Room(this)
			room.cast.join()
			room.cast.refusal = "cast-message-failed-2002"

			room.sender.sendMessage(FakeGoogleCast.NAMESPACE, "{}")

			assertEquals(listOf(CastErrorCodes.REFUSED to "cast-message-failed-2002"), room.codes())
		}

	// cast-behavior 28
	@Test
	fun aSessionThatIsLostIsToldAndDisconnects() =
		runTest {
			val room = Room(this)
			room.cast.join()

			room.cast.senderEvents?.onSessionEnded("cast-session-lost-2005")

			assertEquals(listOf(CastErrorCodes.SESSION_LOST to "cast-session-lost-2005"), room.codes())
			assertEquals(CastSenderEvents.Disconnected, room.events.last())
		}

	// cast-behavior 36
	@Test
	fun aSessionSomebodyEndsIsNoFailure() =
		runTest {
			val room = Room(this)
			room.cast.join()

			room.sender.disconnect()

			assertTrue(room.codes().isEmpty())
		}

	// cast-behavior 53
	@Test
	fun aSignInFunctionThatFailsIsToldWithoutItsCause() =
		runTest {
			val room = Room(this, config = CastConfig(credentials = { error("token service is down") }))

			room.sender.connect()

			assertEquals(listOf(CoreErrorCodes.REFRESH_FAILED to "credentials-unavailable"), room.codes())
		}

	// cast-behavior 11
	@Test
	fun aLoadNobodyAnswersThrowsItsCode() =
		runTest {
			val room = Room(this)
			room.cast.join()
			room.cast.loadAnswer = LoadAnswer.NEVER

			val failure: Throwable? = runCatching { room.sender.load(episode, 0.0) }.exceptionOrNull()

			assertEquals(CastErrorCodes.NO_ANSWER, (failure as? CastException)?.code)
		}

	// cast-behavior 15
	@Test
	fun aLoadTheTelevisionRefusesThrowsItsCode() =
		runTest {
			val room = Room(this)
			room.cast.join()
			room.cast.loadAnswer = LoadAnswer.ERROR

			val failure: Throwable? = runCatching { room.sender.load(episode, 0.0) }.exceptionOrNull()

			assertEquals(CastErrorCodes.REFUSED, (failure as? CastException)?.code)
		}

	private fun Room.codes(): List<Pair<String?, String?>> =
		events.filterIsInstance<CastSenderEvents.Failed>().map { (it.error as? CastException)?.code to it.reason }
}
