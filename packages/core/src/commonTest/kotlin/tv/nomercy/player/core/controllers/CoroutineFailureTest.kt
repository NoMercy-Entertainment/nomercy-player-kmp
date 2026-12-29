// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.errors.CoreErrorCodes
import tv.nomercy.player.core.errors.PlayerError
import tv.nomercy.player.core.errors.stateError
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.testing.FakeMediaBackend
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class CoroutineFailureTest {
	private class PlayerWithWork(
		backend: FakeMediaBackend = FakeMediaBackend(),
	) : ComposedPlayer(backend = backend) {
		fun launchWork(work: suspend () -> Unit): Job = playerScope.launch(start = CoroutineStart.UNDISPATCHED) { work() }
	}

	@Test
	fun eachPlayerReleasesItsEngineOnceAndEndsItsWork() =
		runTest {
			repeat(3) {
				val backend = FakeMediaBackend()
				val player = PlayerWithWork(backend)
				player.setup()
				val work = player.launchWork { awaitCancellation() }

				player.dispose()
				player.dispose()
				work.join()

				assertTrue(work.isCancelled)
				assertEquals(1, backend.releaseCount)
				assertEquals(1, backend.stopCount)
			}
		}

	@Test
	fun disposingThePlayerCancelsItsInFlightWork() =
		runTest {
			val player = PlayerWithWork()
			val work = player.launchWork { awaitCancellation() }

			try {
				assertTrue(work.isActive)
				player.dispose()

				assertTrue(work.isCancelled)
			} finally {
				work.cancel()
				work.join()
			}
		}

	@Test
	fun anUncaughtFailureReachesThePlayerErrorChannelAndOtherWorkSurvives() =
		runTest {
			val player = PlayerWithWork()
			val survivor = player.launchWork { awaitCancellation() }
			val errors = mutableListOf<Pair<String, String>>()
			player.on(CoreEvents.Error) { errors += it.code to it.message }

			try {
				player.launchWork { error("test surface closed") }.join()

				assertEquals(listOf(CoreErrorCodes.CLEANUP_FAILED to "A player coroutine failed: test surface closed"), errors)
				assertTrue(survivor.isActive)
			} finally {
				survivor.cancel()
				survivor.join()
				player.dispose()
			}
		}

	@Test
	fun aPlayerErrorKeepsItsOwnCode() {
		val error: PlayerError = stateError(CoreErrorCodes.PLATFORM_CONTEXT_MISSING, "no context")

		assertSame(error, coroutineFailure(error))
	}

	@Test
	fun anythingElseIsReportedWithWhatItThrew() {
		val cause = IllegalStateException("surface gone")

		val error: PlayerError = coroutineFailure(cause)

		assertEquals(CoreErrorCodes.CLEANUP_FAILED, error.code)
		assertSame(cause, error.cause)
	}
}
