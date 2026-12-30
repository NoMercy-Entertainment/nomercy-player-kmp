// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.plugins.audio

import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.controllers.ComposedPlayer
import tv.nomercy.player.core.controllers.InMemoryStorage
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.ports.FocusChange
import tv.nomercy.player.core.ports.FocusLossKind
import tv.nomercy.player.core.ports.fakes.FakeAudioFocusPort
import tv.nomercy.player.testing.FakeMediaBackend
import tv.nomercy.player.testing.TestItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RestDuckingTest {
	// sound/restore-volume
	@Test
	fun focusReturningRestoresTheListenersChosenLevel() =
		runTest {
			val backend = FakeMediaBackend()
			val player = ComposedPlayer(backend = backend, scope = backgroundScope, storage = InMemoryStorage())
			val port = FakeAudioFocusPort()
			try {
				player.setup(PlayerConfig(audioFocus = false))
				player.queue(listOf(TestItem("tone")))
				player.volume(60)
				val chosen = backend.volume()
				val duck: (Float) -> Unit = { gain -> backend.volume(chosen * gain) }
				player.addPlugin(audioFocusPlugin(player, backgroundScope, duck, openPort = { port }))
				player.play()
				assertTrue(chosen > 0f && chosen < 1f)
				assertEquals(chosen, backend.volume())
				port.simulate(FocusChange.Lost(FocusLossKind.TRANSIENT_CAN_DUCK))
				assertTrue(backend.volume() > 0f && backend.volume() < chosen)
				port.simulate(FocusChange.Gained)
				assertEquals(chosen, backend.volume())
				assertEquals(60, player.volume())
			} finally {
				player.dispose()
				ProcessPlaybackOwner.resetForTest()
			}
		}
}
