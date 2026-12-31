// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.PreventReason
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.testing.FakeMediaBackend
import tv.nomercy.player.testing.TestItem
import kotlin.test.Test
import kotlin.test.assertEquals

class BeforeEventTimeoutTest {
	private class Outcome(
		val loadedUrls: List<String>,
		val refusals: List<String>,
	)

	private suspend fun loadHeldFor(
		heldMs: Long,
		config: PlayerConfig,
	): Outcome {
		val backend = FakeMediaBackend()
		val player = ComposedPlayer(backend = backend).apply { setup(config) }
		val refusals: MutableList<String> = mutableListOf()
		player.on(CoreEvents.LoadPrevented) { refusals += it.reason }
		player.on(CoreEvents.BeforeLoad) { event -> event.delay { delay(heldMs) } }

		player.load(TestItem("a"))

		return Outcome(backend.loadedUrls.toList(), refusals)
	}

	@Test
	fun aLongerLimitWaitsForASlowListener() =
		runTest {
			val outcome = loadHeldFor(heldMs = 15_000, PlayerConfig(beforeEventTimeoutMs = 20_000))

			assertEquals(emptyList(), outcome.refusals)
			assertEquals(listOf("https://example.test/a"), outcome.loadedUrls)
		}

	@Test
	fun aShorterLimitRefusesSooner() =
		runTest {
			val outcome = loadHeldFor(heldMs = 5_000, PlayerConfig(beforeEventTimeoutMs = 1_000))

			assertEquals(listOf(PreventReason.DelayTimeout), outcome.refusals)
			assertEquals(emptyList(), outcome.loadedUrls)
		}

	@Test
	fun theDefaultLimitIsTenSeconds() =
		runTest {
			assertEquals(emptyList(), loadHeldFor(heldMs = 9_000, PlayerConfig()).refusals)
			assertEquals(
				listOf(PreventReason.DelayTimeout),
				loadHeldFor(heldMs = 11_000, PlayerConfig()).refusals,
			)
		}
}
