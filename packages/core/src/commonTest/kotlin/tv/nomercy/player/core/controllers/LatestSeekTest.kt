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
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.testing.FakeMediaBackend
import kotlin.test.Test
import kotlin.test.assertEquals

class LatestSeekTest {
	// Lands a seek only when the test says so, as a real engine does some time later.
	private class LateEngine : FakeMediaBackend() {
		override fun currentTime(seconds: Double) {
			seekedTo += seconds
		}

		fun tick(seconds: Double) {
			currentTimeValue = seconds
			fire(CanonicalBackendEvent.TIME_UPDATE)
		}
	}

	private suspend fun playingAt(seconds: Double): Pair<ComposedPlayer, LateEngine> {
		val engine = LateEngine()
		val player = ComposedPlayer(engine)
		player.setup()
		engine.tick(seconds)
		return player to engine
	}

	@Test
	fun quickSkipsCountFromTheNewestTargetWhileEarlierOnesStillLand() =
		runTest {
			val (player, engine) = playingAt(40.0)
			val reported = mutableListOf<Double>()
			player.on(CoreEvents.Time) { reported += it.time }
			player.forward()
			player.seekStep(20.0)
			engine.tick(40.25)
			player.rewind()
			engine.tick(50.0)
			player.forward()
			assertEquals(listOf(50.0, 30.0, 50.0), engine.seekedTo)
			engine.tick(30.0)
			assertEquals(50.0, player.time())
			engine.tick(50.0)
			engine.tick(51.0)
			assertEquals(51.0, player.time())
			assertEquals(listOf(50.0, 51.0), reported)
		}

	@Test
	fun anEngineThatLandsBesideTheTargetIsBelieved() =
		runTest {
			val (player, engine) = playingAt(40.0)
			player.time(60.0)
			engine.tick(40.25)
			assertEquals(60.0, player.time())
			engine.tick(58.7)
			assertEquals(58.7, player.time())
		}

	@Test
	fun anEngineThatRefusesASeekDoesNotStopTheClock() =
		runTest {
			val (player, engine) = playingAt(40.0)
			player.time(60.0)
			engine.tick(41.0)
			assertEquals(60.0, player.time())
			engine.tick(42.0)
			assertEquals(42.0, player.time())
		}
}
