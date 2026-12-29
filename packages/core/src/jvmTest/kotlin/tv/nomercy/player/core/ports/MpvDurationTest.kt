// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import kotlinx.coroutines.runBlocking
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals

private const val DURATION: String = "duration"
private const val DEADLINE_MS: Long = 3_000L

class MpvDurationTest {
	private val properties: MutableMap<String, String> = ConcurrentHashMap()
	private val told: MutableList<Double> = CopyOnWriteArrayList()

	private fun waitFor(count: Int) {
		val deadline: Long = System.currentTimeMillis() + DEADLINE_MS
		while (told.size < count && System.currentTimeMillis() < deadline) Thread.onSpinWait()
	}

	@Test
	fun anUnboundedSourceIsLiveWithoutAnInfiniteLength() {
		val mpv = FakeLibMpv(builtIn = mapOf(DURATION to "inf"))
		val engine = MpvVideoBackend(mpv.library, witness = null)
		try {
			assertEquals(true, engine.isLive())
			assertEquals(0.0, engine.duration())
		} finally {
			engine.release()
		}
	}

	@Test
	fun aLengthThatChangesAfterTheTitleOpenedIsSaid() {
		val mpv =
			FakeLibMpv(
				builtIn = properties,
				nextEvent = {
					TimeUnit.MILLISECONDS.sleep(20)
					null
				},
			)
		properties[DURATION] = "600"
		val engine = MpvVideoBackend(mpv.library, witness = null)
		engine.on(CanonicalBackendEvent.LOADED_METADATA) { told += engine.duration() }
		engine.on(CanonicalBackendEvent.DURATION_CHANGE) { told += engine.duration() }
		runBlocking { engine.load("film.mkv", LoadOptions()) }
		waitFor(1)

		properties[DURATION] = "900"
		waitFor(2)

		assertEquals(listOf(600.0, 900.0), told)
		engine.release()
	}
}
