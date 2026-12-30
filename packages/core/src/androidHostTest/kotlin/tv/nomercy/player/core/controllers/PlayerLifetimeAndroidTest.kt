// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.ports.PlatformEnvironment
import tv.nomercy.player.testing.FakeMediaBackend
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlayerLifetimeAndroidTest {
	// system-setup/player-builds-without-store
	@Test
	fun beforeAndroidInstallsAContextPreferencesLastForOnePlayerOnly() =
		runTest {
			assertFalse(PlatformEnvironment.isInstalled())
			val player = ComposedPlayer(FakeMediaBackend(), scope = backgroundScope)
			val key = "captions"
			assertTrue(player.rootStorage is InMemoryStorage)
			player.rootStorage.set(key, "enabled")
			assertEquals("enabled", player.rootStorage.get(key))
			player.dispose()

			val reopened = ComposedPlayer(FakeMediaBackend(), scope = backgroundScope)
			assertNull(reopened.rootStorage.get(key))
			reopened.dispose()
		}
}
