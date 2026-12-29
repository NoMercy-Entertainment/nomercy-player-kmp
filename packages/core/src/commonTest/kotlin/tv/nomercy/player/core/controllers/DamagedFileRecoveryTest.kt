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
import tv.nomercy.player.core.device.ReasonCode
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.PlayerErrorEvent
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.core.ports.EngineFailure
import tv.nomercy.player.testing.FakeMediaBackend
import tv.nomercy.player.testing.TestItem
import kotlin.test.Test
import kotlin.test.assertEquals

/** A damaged plain file plays on after the damaged place, and ends with its reason when that fails. */
class DamagedFileRecoveryTest {
	private val backend = FakeMediaBackend()
	private val errors: MutableList<PlayerErrorEvent> = mutableListOf()
	private val warnings: MutableList<PlayerErrorEvent> = mutableListOf()

	private suspend fun TestScope.playing() {
		val player = ComposedPlayer(backend = backend, scope = backgroundScope)
		player.on(CoreEvents.Error) { errors += it }
		player.on(CoreEvents.Warning) { warnings += it }
		player.queue(listOf(TestItem("a")))
		player.setup()
		player.play()
		backend.durationValue = 8.0
		backend.fire(CanonicalBackendEvent.CAN_PLAY)
		runCurrent()
	}

	private fun TestScope.breakAt(seconds: Double) {
		backend.currentTimeValue = seconds
		val failure = EngineFailure("ERROR_CODE_DECODING_FAILED", httpStatus = 0, ReasonCode.MEASURED_DECODE_ERROR)
		backend.fire(CanonicalBackendEvent.ERROR, failure)
		runCurrent()
	}

	@Test
	fun eachNewDamageIsSkippedFurtherUntilTheNextJumpReachesTheEnd() =
		runTest {
			playing()
			breakAt(2.9)
			breakAt(3.9)

			assertEquals(listOf(3_900L, 5_900L), backend.loadedOptions.takeLast(2).map { it.startPositionMs })
			assertEquals(listOf("core:media/decode-skip", "core:media/decode-skip"), warnings.map { it.code })
			assertEquals(emptyList(), errors)

			breakAt(5.9)

			assertEquals(ReasonCode.MEASURED_DECODE_ERROR, errors.single().reason)
		}
}
