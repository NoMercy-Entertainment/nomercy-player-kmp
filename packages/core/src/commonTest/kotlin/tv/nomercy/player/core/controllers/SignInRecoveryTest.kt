// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.device.ReasonCode
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.PlayerErrorEvent
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.core.ports.Clock
import tv.nomercy.player.core.ports.EngineFailure
import tv.nomercy.player.core.ports.defaultClock
import tv.nomercy.player.testing.FakeMediaBackend
import tv.nomercy.player.testing.TestItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A sign-in that runs out halfway is renewed for a known time, then the player says so. */
class SignInRecoveryTest {
	private val backend = FakeMediaBackend()
	private val errors: MutableList<PlayerErrorEvent> = mutableListOf()
	private var renewals: Int = 0

	private suspend fun TestScope.playing(clock: Clock = defaultClock()): ComposedPlayer {
		val player =
			object : ComposedPlayer(backend = backend, scope = backgroundScope, clock = clock) {
				override suspend fun refreshAuth(): Boolean {
					renewals += 1
					return true
				}
			}
		player.on(CoreEvents.Error) { errors += it }
		player.queue(listOf(TestItem("a")))
		player.setup()
		player.play()
		backend.fire(CanonicalBackendEvent.CAN_PLAY)
		runCurrent()
		return player
	}

	@Test
	fun renewalReopensTheDirectStreamOverTheQueue() =
		runTest {
			val player = playing()
			val stream = TestItem("stream")
			player.load(stream)
			player.play()
			backend.fire(CanonicalBackendEvent.CAN_PLAY)
			runCurrent()
			refuse()

			assertEquals(1, renewals)
			assertEquals(listOf(stream.url, stream.url), backend.loadedUrls.takeLast(2))
		}

	private fun TestScope.refuse() {
		val failure = EngineFailure("ERROR_CODE_IO_BAD_HTTP_STATUS", httpStatus = 401, ReasonCode.ACCESS_DENIED)
		backend.fire(CanonicalBackendEvent.ERROR, failure)
		advanceTimeBy(5_001)
		runCurrent()
	}

	@Test
	fun a401HalfwayAsksForANewSignInAndLoadsAgain() =
		runTest {
			playing()
			val loads: Int = backend.loadedUrls.size
			refuse()

			assertEquals(1 to loads + 1, renewals to backend.loadedUrls.size)
			assertEquals(emptyList(), errors)
		}

	@Test
	fun slowRefusalsStillEndWithin40Seconds() =
		runTest {
			val time = this
			val clock =
				object : Clock {
					override fun now(): Long = time.testScheduler.currentTime
				}
			playing(clock)
			while (errors.isEmpty() && testScheduler.currentTime < 120_000) {
				refuse()
				advanceTimeBy(2_000)
			}

			assertTrue(testScheduler.currentTime <= 47_000, "ended after ${testScheduler.currentTime} ms")
		}

	@Test
	fun after40SecondsOfRefusalsTheErrorSaysAccessDenied() =
		runTest {
			playing()
			repeat(9) { refuse() }

			assertEquals(8, renewals)
			assertEquals(ReasonCode.ACCESS_DENIED, errors.single().reason)
		}
}
