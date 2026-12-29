// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.device.Part
import tv.nomercy.player.core.device.ReasonCode
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.core.ports.EngineFailure
import tv.nomercy.player.testing.FakeMediaBackend
import tv.nomercy.player.testing.TestItem
import kotlin.test.Test
import kotlin.test.assertEquals

/** The reason of an engine failure on its way to the app. */
class FailureReasonEventTest {
	private val backend = FakeMediaBackend()
	private val reasons: MutableList<ReasonCode?> = mutableListOf()
	private val failedItems: MutableList<String> = mutableListOf()
	private var timesGivenUp: Int = 0

	private suspend fun TestScope.playing(): ComposedPlayer {
		val player = ComposedPlayer(backend = backend, scope = backgroundScope)
		player.on(CoreEvents.Error) { reasons += it.reason }
		player.on(CoreEvents.ItemFailed) { failedItems += it.item.id }
		player.queue(listOf(TestItem("a"), TestItem("b")))
		player.setup()
		player.play()
		return player
	}

	private fun TestScope.failToDecode() {
		val failure = EngineFailure("ERROR_CODE_DECODING_FAILED", httpStatus = 0, ReasonCode.MEASURED_DECODE_ERROR)
		failure.givenUp = { timesGivenUp += 1 }
		backend.fire(CanonicalBackendEvent.ERROR, failure)
		runCurrent()
	}

	@Test
	fun aFailureThatNoReloadRepairsReachesTheAppWithItsReason() =
		runTest {
			playing()

			failToDecode()
			assertEquals(emptyList(), reasons)
			assertEquals(0, timesGivenUp, "one bad moment is no proof against the source")

			failToDecode()
			assertEquals(listOf<ReasonCode?>(ReasonCode.MEASURED_DECODE_ERROR), reasons)
			assertEquals(1, timesGivenUp)
		}

	@Test
	fun aSourceThatCannotPlayHereIsNamedAsTheWebNamesIt() =
		runTest {
			val player = playing()
			val codes: MutableList<String> = mutableListOf()
			player.on(CoreEvents.Error) { codes += it.code }

			failToDecode()
			failToDecode()

			assertEquals(listOf("core:media/decode-fatal-all"), codes)
		}

	@Test
	fun thePartAnEngineBlamesReachesTheApp() =
		runTest {
			val player = playing()
			val parts: MutableList<Any?> = mutableListOf()
			player.on(CoreEvents.Error) { parts += it.context["part"] }
			val code = "core:media/decode-fatal-all"
			val failure = EngineFailure(code, httpStatus = 0, ReasonCode.MEASURED_BLACK_PICTURE)
			failure.part = Part.VIDEO_DECODER

			// Once: a whole code is reported at once, with no reload in between.
			backend.fire(CanonicalBackendEvent.ERROR, failure)
			runCurrent()

			assertEquals(listOf<Any?>(Part.VIDEO_DECODER.id), parts)
		}

	@Test
	fun aDecodeErrorAfterNextIsNoAnswerOfTheServer() =
		runTest {
			val player = playing()
			player.next()
			// The fake can play at once, which ends the claim of next(); a real engine still loads here.
			player.context.loadFailureHandler = { true }

			failToDecode()
			failToDecode()

			// The server never answered, and the title is still over.
			assertEquals(listOf("b"), failedItems)
			assertEquals(listOf<ReasonCode?>(ReasonCode.MEASURED_DECODE_ERROR), reasons)
		}
}
