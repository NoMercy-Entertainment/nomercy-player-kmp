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
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.player.ActionOptions
import tv.nomercy.player.core.player.ActionSource
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.testing.FakeMediaBackend
import tv.nomercy.player.testing.TestItem
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class ControlVisibilityTest {
	private suspend fun TestScope.playWithDelay(
		delayMs: Long,
		visibility: MutableList<Boolean>,
	): ComposedPlayer {
		val backend = FakeMediaBackend().apply { durationValue = 120.0 }
		val player = ComposedPlayer(backend, scope = backgroundScope)
		player.on(CoreEvents.Activity) { visibility += it.active }
		player.setup(PlayerConfig(inactivityMs = delayMs))
		player.queue(listOf(TestItem("clip", "https://example.com/clip.mp4")))
		player.play()
		return player
	}

	// controls-1/hide-delay-per-surface
	@Test
	fun trailersHideAtFourSecondsAndMoviesAtFive() =
		runTest {
			for (delayMs in listOf(4_000L, 5_000L)) {
				val visibility = mutableListOf<Boolean>()
				val player = playWithDelay(delayMs, visibility)
				runCurrent()
				advanceTimeBy(delayMs - 1L)
				runCurrent()
				assertEquals(listOf(true), visibility, "early fade at $delayMs ms")
				advanceTimeBy(1L)
				runCurrent()
				assertEquals(listOf(true, false), visibility, "late fade at $delayMs ms")
				player.dispose()
			}
		}

	// controls-1/program-seek-keeps-hidden
	@Test
	fun onlyAViewerSeekRevealsHiddenControls() =
		runTest {
			val visibility = mutableListOf<Boolean>()
			val player = playWithDelay(4_000L, visibility)
			advanceTimeBy(4_001L)
			assertEquals(listOf(true, false), visibility)
			player.time(20.0, ActionOptions(source = ActionSource.PLUGIN))
			assertEquals(20.0, player.time())
			player.time(40.0, ActionOptions(source = ActionSource.REMOTE))
			assertEquals(40.0, player.time())
			runCurrent()
			assertEquals(listOf(true, false), visibility)
			player.time(60.0, ActionOptions(source = ActionSource.USER))
			runCurrent()
			assertEquals(60.0, player.time())
			assertEquals(listOf(true, false, true), visibility)
		}
}
