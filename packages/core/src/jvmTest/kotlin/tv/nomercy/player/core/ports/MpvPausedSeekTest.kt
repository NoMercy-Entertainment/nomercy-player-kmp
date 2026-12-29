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
import kotlin.test.assertContains

private const val DEADLINE_MS: Long = 5_000L
private const val PAUSED_AT: Double = 10.0
private const val SOUGHT: Double = 40.0

class MpvPausedSeekTest {
	private val properties: MutableMap<String, String> = ConcurrentHashMap()
	private val told: MutableList<Any?> = CopyOnWriteArrayList()

	private fun waitFor(seconds: Double) {
		val deadline: Long = System.currentTimeMillis() + DEADLINE_MS
		while (seconds !in told && System.currentTimeMillis() < deadline) Thread.onSpinWait()
	}

	@Test
	fun aSeekOnAPausedFilmReportsItsPlace() {
		val mpv =
			FakeLibMpv(
				builtIn = properties,
				nextEvent = {
					TimeUnit.MILLISECONDS.sleep(20)
					null
				},
			)
		val engine = MpvVideoBackend(mpv.library, witness = null)
		engine.on(CanonicalBackendEvent.TIME_UPDATE) { told += it }
		properties["pause"] = "yes"
		properties["time-pos"] = PAUSED_AT.toString()
		runBlocking { engine.load("film.mkv", LoadOptions()) }
		waitFor(PAUSED_AT)

		engine.currentTime(SOUGHT)
		properties["time-pos"] = SOUGHT.toString()
		waitFor(SOUGHT)

		assertContains(told, SOUGHT)
		engine.release()
	}
}
