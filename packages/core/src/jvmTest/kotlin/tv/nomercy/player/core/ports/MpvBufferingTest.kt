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

private const val DEADLINE_MS: Long = 5_000L
private const val PLAYING: String = "playing"
private const val WAITING: String = "waiting"
private const val CACHE_PAUSE: String = "paused-for-cache"

/** mpv raises nothing when its cache fills again, so the engine says `playing` itself. */
class MpvBufferingTest {
	private val properties: MutableMap<String, String> = ConcurrentHashMap()
	private val told: MutableList<String> = CopyOnWriteArrayList()

	private fun waitFor(count: Int) {
		val deadline: Long = System.currentTimeMillis() + DEADLINE_MS
		while (told.size < count && System.currentTimeMillis() < deadline) Thread.onSpinWait()
	}

	@Test
	fun aCacheThatFillsAgainPlaysOn() {
		val mpv =
			FakeLibMpv(
				builtIn = properties,
				nextEvent = {
					TimeUnit.MILLISECONDS.sleep(20)
					null
				},
			)
		val engine = MpvVideoBackend(mpv.library, witness = null)
		engine.on(CanonicalBackendEvent.PLAYING) { told += PLAYING }
		engine.on(CanonicalBackendEvent.WAITING) { told += WAITING }
		runBlocking { engine.load("song.flac", LoadOptions(autoplay = true)) }
		waitFor(1)

		properties[CACHE_PAUSE] = "yes"
		waitFor(2)
		properties[CACHE_PAUSE] = "no"
		waitFor(3)

		assertEquals(listOf(PLAYING, WAITING, PLAYING), told)
		engine.release()
	}
}
