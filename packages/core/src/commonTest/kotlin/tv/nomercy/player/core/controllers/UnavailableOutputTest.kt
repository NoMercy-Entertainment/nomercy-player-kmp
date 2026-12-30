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
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class UnavailableOutputTest {
	@Test
	fun missingEngineIsReportedWithoutStoppingThePlayer() =
		runTest {
			val player = ComposedPlayer(scope = backgroundScope)
			val warnings = mutableListOf<String>()
			player.on(CoreEvents.Warning) { warnings += it.code }
			assertFalse(player.audioOutput("17"))
			assertEquals(listOf("core:player/backend-missing"), warnings)
		}
}
