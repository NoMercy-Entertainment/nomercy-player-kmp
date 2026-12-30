// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals

class MpvConstructionTest {
	@Test
	fun aPollThatOvertakesConstructionCompletesWithoutAnError() {
		val bus = StringEventBus()
		val errors = mutableListOf<Any?>()
		val times = mutableListOf<Any?>()
		bus.on(BackendEvents.STREAM_ERROR) { errors += it }
		bus.on(BackendEvents.TIME_UPDATE) { times += it }
		val mpv = FakeLibMpv(mapOf("time-pos" to "1.25"))
		val engine = MpvVideoBackend(mpv.library, bus = bus, poller = ImmediatePoll())
		try {
			assertEquals(emptyList(), errors)
			assertEquals(listOf<Any?>(1.25), times)
		} finally {
			engine.release()
		}
	}

	// Run the entire first tick before the constructor can advance another line.
	private class ImmediatePoll : ScheduledThreadPoolExecutor(1) {
		override fun scheduleAtFixedRate(
			command: Runnable,
			initialDelay: Long,
			period: Long,
			unit: TimeUnit,
		): ScheduledFuture<*> = schedule(command, 0L, unit).also { it.get(5, TimeUnit.SECONDS) }
	}
}
