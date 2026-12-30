// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.plugin

import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.controllers.ComposedPlayer
import tv.nomercy.player.core.player.ActionOptions
import tv.nomercy.player.core.player.ActionSource
import tv.nomercy.player.core.player.RepeatState
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.core.ports.fakes.FakeSystemTransport
import tv.nomercy.player.testing.FakeMediaBackend
import tv.nomercy.player.testing.TestItem
import kotlin.test.Test
import kotlin.test.assertEquals

class SessionRepeatTest {
	private val backend = FakeMediaBackend().apply { durationValue = 1800.0 }
	private val lockScreen = FakeSystemTransport()

	private fun tick(seconds: Double) {
		backend.currentTimeValue = seconds
		backend.fire(CanonicalBackendEvent.TIME_UPDATE)
	}

	// The same title again sends no item change, so nothing else resets the clock of the lock screen.
	@Test
	fun aTitleThatStartsOverStartsOverOnTheLockScreen() =
		runTest {
			val player = ComposedPlayer(backend, scope = backgroundScope)
			player.setup()
			player.addPlugin(MediaSessionPlugin(PlayerTransportCommands(player, this)) { lockScreen })
			player.queue(listOf(TestItem("a")))
			player.play()
			player.repeatState(RepeatState.ONE)
			tick(1799.0)
			player.pause()
			assertEquals(1_799_000L, lockScreen.lastPositionMs)
			player.play()

			backend.fire(CanonicalBackendEvent.ENDED)
			player.next(ActionOptions(source = ActionSource.AUTO_ADVANCE))
			tick(0.5)

			assertEquals(500L, lockScreen.lastPositionMs)
		}
}
