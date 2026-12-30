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
import tv.nomercy.player.core.ports.LiveStreamBackend
import tv.nomercy.player.core.ports.TimeRange
import tv.nomercy.player.testing.FakeMediaBackend
import kotlin.test.Test
import kotlin.test.assertEquals

class RestSeekBoundsTest {
	// seek/live-window
	@Test
	fun bothEndsOfTheLiveWindowLimitASeek() =
		runTest {
			val engine =
				object : FakeMediaBackend(), LiveStreamBackend {
					override fun isLive(): Boolean = true

					override fun seekableRanges(): List<TimeRange> = listOf(TimeRange(120.0, 180.0))
				}
			val player = ComposedPlayer(engine, storage = InMemoryStorage())
			player.setup()
			try {
				engine.currentTimeValue = 150.0
				engine.fire(CanonicalBackendEvent.TIME_UPDATE)
				player.time(30.0)
				player.time(200.0)
				assertEquals(listOf(120.0, 180.0), engine.seekedTo)
			} finally {
				player.dispose()
			}
		}

	// seek/unbuffered
	@Test
	fun aSeekStaysPendingUntilTheTargetIsBuffered() =
		runTest {
			val engine =
				object : FakeMediaBackend() {
					override fun currentTime(seconds: Double) {
						seekedTo += seconds
						fire(CanonicalBackendEvent.WAITING)
					}
				}
			val player = ComposedPlayer(engine, storage = InMemoryStorage())
			player.setup()
			try {
				val completed = mutableListOf<Double>()
				player.on(CoreEvents.Seeked) { completed += engine.buffered() }
				engine.durationValue = 120.0
				engine.bufferedValue = 10.0
				engine.fire(CanonicalBackendEvent.TIME_UPDATE)
				player.time(80.0)
				engine.bufferedValue = 85.0
				engine.currentTimeValue = engine.seekedTo.single()
				engine.fire(CanonicalBackendEvent.CAN_PLAY)
				engine.fire(CanonicalBackendEvent.TIME_UPDATE)
				assertEquals(listOf(85.0), completed)
				assertEquals(80.0, player.time())
			} finally {
				player.dispose()
			}
		}
}
