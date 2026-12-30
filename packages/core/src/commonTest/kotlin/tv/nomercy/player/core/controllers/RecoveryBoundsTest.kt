// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import kotlinx.coroutines.ExperimentalCoroutinesApi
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
import tv.nomercy.player.testing.FakeMediaBackend
import tv.nomercy.player.testing.TestItem
import kotlin.test.Test
import kotlin.test.assertEquals

/** Every way of loading again has an end. */
@OptIn(ExperimentalCoroutinesApi::class)
class RecoveryBoundsTest {
	private val backend = FakeMediaBackend()
	private val errors: MutableList<PlayerErrorEvent> = mutableListOf()

	private suspend fun TestScope.playing(): ComposedPlayer {
		val time = this
		val clock =
			object : Clock {
				override fun now(): Long = time.testScheduler.currentTime
			}
		val player = ComposedPlayer(backend = backend, scope = backgroundScope, clock = clock)
		player.on(CoreEvents.Error) { errors += it }
		player.queue(listOf(TestItem("a"), TestItem("b")))
		player.setup()
		player.play()
		runCurrent()
		return player
	}

	private fun TestScope.fail(
		failure: EngineFailure,
		atSeconds: Double,
	) {
		backend.currentTimeValue = atSeconds
		backend.fire(CanonicalBackendEvent.ERROR, failure)
		advanceTimeBy(38_000)
		runCurrent()
	}

	private fun decodeFailure(): EngineFailure =
		EngineFailure("ERROR_CODE_DECODING_FAILED", httpStatus = 0, ReasonCode.MEASURED_DECODE_ERROR)

	@Test
	fun aFailureTheEngineGaveUpOnIsNotLoadedAgain() =
		runTest {
			playing()
			val loads: Int = backend.loadedUrls.size
			val failure = EngineFailure("ERROR_CODE_IO_UNSPECIFIED", httpStatus = 0, ReasonCode.SOURCE_CORRUPT)
			failure.isFinal = true
			fail(failure, atSeconds = 4.0)

			assertEquals(loads to ReasonCode.SOURCE_CORRUPT, backend.loadedUrls.size to errors.single().reason)
		}

	@Test
	fun aDecoderThatKeepsFailingAtTheSamePlaceEndsTheItem() =
		runTest {
			playing()
			val loads: Int = backend.loadedUrls.size
			repeat(6) { fail(decodeFailure(), atSeconds = 2.9) }

			assertEquals(loads + 5 to 1, backend.loadedUrls.size to errors.size)
		}

	// line/stuck-limit
	@Test
	fun onlyRealProgressRestoresTheReloadBudgetAtAFrozenFrame() =
		runTest {
			playing()
			val loads: Int = backend.loadedUrls.size
			repeat(5) { fail(decodeFailure(), atSeconds = 2.9) }
			assertEquals(loads + 5, backend.loadedUrls.size)
			backend.currentTimeValue = 600.0
			backend.fire(CanonicalBackendEvent.TIME_UPDATE)
			runCurrent()
			fail(decodeFailure(), atSeconds = 600.0)

			assertEquals(loads + 6 to 0, backend.loadedUrls.size to errors.size)
			assertEquals(600_000L, backend.loadedOptions.last().startPositionMs)
		}

	@Test
	fun aLoadOfTheViewerStartsAfresh() =
		runTest {
			val player = playing()
			repeat(5) { fail(decodeFailure(), atSeconds = 2.9) }
			player.next()
			player.previous()
			runCurrent()
			val loads: Int = backend.loadedUrls.size
			fail(decodeFailure(), atSeconds = 2.9)

			assertEquals(loads + 1 to 0, backend.loadedUrls.size to errors.size)
		}
}
