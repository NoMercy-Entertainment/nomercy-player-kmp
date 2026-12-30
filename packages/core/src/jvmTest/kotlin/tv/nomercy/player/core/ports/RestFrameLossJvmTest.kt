// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import tv.nomercy.player.core.device.MeasuredFailure
import tv.nomercy.player.core.device.ReasonCode
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RestFrameLossJvmTest {
	private val picture =
		ConcurrentHashMap(
			mapOf(
				"edition-list/count" to "2",
				"edition-list/0/title" to "Bitrate: 1 Mbps (h264 640x360 24 fps)",
				"edition-list/1/title" to "Bitrate: 5 Mbps (h264 1920x1080 24 fps)",
				"current-edition" to "1",
				"container-fps" to "24",
				"demuxer-cache-duration" to "30",
				"demuxer-cache-time" to "50",
				"cache-speed" to "5000000",
				"time-pos" to "0",
				"decoder-frame-drop-count" to "0",
			),
		)

	// quality/frame-loss
	@Test
	fun sustainedFrameLossSelectsALighterEditionDespiteFastDownloads() {
		val decoder = FakeLibMpv(picture)
		val engine = MpvVideoBackend(decoder.library)
		val failures = CopyOnWriteArrayList<ReasonCode>()
		engine.on(CanonicalBackendEvent.SOURCE_MEASURED) { if (it is MeasuredFailure) failures += it.reason }
		try {
			runBlocking {
				withTimeout(15_000) {
					engine.load("film.mkv", LoadOptions(autoplay = true))
					awaitUpTo(2_000) { engine.ladder.applied?.height == 1080 }
					assertEquals(1080, engine.ladder.applied?.height)
					for (second in 1..14) advance(engine, second)
					awaitUpTo(2_000) { decoder.valuesOf("edition").lastOrNull() == "0" }
				}
			}
			assertTrue(ReasonCode.MEASURED_DROPPED_FRAMES in failures, "measured $failures")
			assertEquals("0", decoder.valuesOf("edition").lastOrNull(), "the 360p edition must replace 1080p")
		} finally {
			engine.release()
		}
	}

	private suspend fun advance(
		engine: MpvVideoBackend,
		second: Int,
	) {
		val reached = kotlinx.coroutines.CompletableDeferred<Unit>()
		val listener: (Any?) -> Unit = { if (engine.currentTime() == second.toDouble()) reached.complete(Unit) }
		engine.on(BackendEvents.TIME_UPDATE, listener)
		try {
			picture["decoder-frame-drop-count"] = (second * 10).toString()
			picture["time-pos"] = second.toString()
			reached.await()
		} finally {
			engine.off(BackendEvents.TIME_UPDATE, listener)
		}
	}
}
