// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.player.BufferState
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.core.ports.ScreenChangeWait
import tv.nomercy.player.testing.FakeMediaBackend
import tv.nomercy.player.testing.TestItem
import kotlin.test.Test
import kotlin.test.assertEquals

// A film held for the screen is waiting. It is not a stall: nothing is wrong with the source.
class ScreenChangeWaitTest {
	@Test
	fun aWaitForTheScreenReadsAsLoadingAndCountsNoStall() =
		runTest {
			val backend = FakeMediaBackend()
			val player = ComposedPlayer(backend = backend)
			var stalls = 0
			player.on(CoreEvents.BackendWaiting) { stalls++ }
			player.queue(listOf(TestItem("a")))
			player.setup()
			player.play()
			backend.fire(CanonicalBackendEvent.CAN_PLAY)
			backend.fire(CanonicalBackendEvent.PLAYING)

			backend.fire(CanonicalBackendEvent.WAITING, ScreenChangeWait)

			assertEquals(BufferState.LOADING, player.bufferState())
			assertEquals(0, stalls)

			backend.fire(CanonicalBackendEvent.PLAYING)

			assertEquals(BufferState.IDLE, player.bufferState())
		}
}
