// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import tv.nomercy.player.core.controllers.ComposedPlayer
import tv.nomercy.player.core.controllers.InMemoryStorage
import tv.nomercy.player.testing.TestItem
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RestStreamJvmTest {
	@get:Rule
	val folder = TemporaryFolder()

	// lifetime/detach-buffer
	@Test
	fun theOldLiveStreamIsDetachedBeforeTheReplacementStartsLoading() =
		runBlocking {
			val playlist = folder.newFile("live.m3u8")
			playlist.writeText("#EXTM3U\n#EXT-X-TARGETDURATION:5\n#EXT-X-MEDIA-SEQUENCE:4\n#EXTINF:5,\npart.ts\n")
			val decoder = FakeLibMpv()
			val engine = MpvVideoBackend(decoder.library, witness = null)
			try {
				engine.load(playlist.path, LoadOptions())
				assertTrue(engine.isLive())
				val boundary = decoder.commands.size
				val loading = mutableListOf<Pair<Boolean, List<List<String>>>>()
				engine.on(BackendEvents.LOAD_START) { loading += engine.isLive() to decoder.commands.drop(boundary) }
				engine.load("replacement.mp4", LoadOptions())
				assertEquals(listOf(false to listOf(listOf("stop"))), loading)
				assertEquals(listOf("loadfile", "replacement.mp4", "replace"), decoder.commands.last())
				assertFalse(engine.isLive())
			} finally {
				engine.release()
			}
		}

	// picture/late-frames
	@Test
	fun theAppSeesTheCombinedDecoderAndDisplayDropsAsPlaybackCatchesUp() =
		runBlocking {
			val properties = ConcurrentHashMap(mapOf("container-fps" to "24", "duration" to "120"))
			val engine = MpvVideoBackend(FakeLibMpv(properties).library, witness = null)
			val player = ComposedPlayer(engine, storage = InMemoryStorage())
			val times = LinkedBlockingQueue<Double>()
			try {
				player.setup()
				engine.on(BackendEvents.TIME_UPDATE) { if (it is Double) times.add(it) }
				player.load(TestItem("movie", url = "movie.mp4"), LoadOptions(autoplay = true))
				properties["time-pos"] = "1"
				assertEquals(1.0, times.poll(5, TimeUnit.SECONDS))
				properties["decoder-frame-drop-count"] = "3"
				properties["frame-drop-count"] = "2"
				properties["time-pos"] = "2"
				assertEquals(2.0, times.poll(5, TimeUnit.SECONDS))
				awaitUpTo(2000) { player.metrics().droppedFrames == 5.0 }
				assertEquals(5.0, player.metrics().droppedFrames)
			} finally {
				player.dispose()
			}
		}
}
