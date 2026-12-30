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
import java.util.concurrent.LinkedBlockingQueue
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
	private val told = LinkedBlockingQueue<String>()

	private fun nextEvent(): String? = told.poll(DEADLINE_MS, TimeUnit.MILLISECONDS)

	// sound/buffer-rate
	@Test
	fun playbackResumesAtTheChosenSpeedAfterBuffering() {
		properties["duration"] = "60"
		properties["time-pos"] = "10"
		properties["track-list/count"] = "1"
		properties["track-list/0/type"] = "audio"
		val mpv = FakeLibMpv(builtIn = properties)
		val engine = MpvVideoBackend(mpv.library, witness = null)
		try {
			engine.on(CanonicalBackendEvent.PLAYING) { told += PLAYING }
			engine.on(CanonicalBackendEvent.WAITING) { told += WAITING }
			runBlocking { engine.load("song.flac", LoadOptions(autoplay = true)) }
			assertEquals(PLAYING, nextEvent())
			engine.playbackRate(1.5)
			properties[CACHE_PAUSE] = "yes"
			assertEquals(WAITING, nextEvent())
			properties["time-pos"] = "11"
			properties[CACHE_PAUSE] = "no"
			assertEquals(PLAYING, nextEvent())
			assertEquals(1.5, engine.playbackRate())
		} finally {
			engine.release()
		}
	}
}
