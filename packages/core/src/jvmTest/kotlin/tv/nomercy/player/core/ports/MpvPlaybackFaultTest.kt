// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import tv.nomercy.player.core.controllers.ComposedPlayer
import tv.nomercy.player.core.controllers.InMemoryStorage
import tv.nomercy.player.core.events.CoreEvents
import java.io.File
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val PLAYLIST = "/film.m3u8"
private const val MIDDLE = "/seg1.ts"
private const val FIRST = "/seg0.ts"
private const val LAST = "/seg2.ts"
private const val FINISH_MS = 20_000L

class MpvPlaybackFaultTest : VideoFrameSink {
	private val frames = AtomicInteger()
	private val framesAtWarning = AtomicInteger()
	private val requests = CopyOnWriteArrayList<String>()
	private val warnings = CopyOnWriteArrayList<String>()
	private val outcomes = CopyOnWriteArrayList<String>()

	override fun format(
		width: Int,
		height: Int,
	) = Unit

	override fun display(picture: ByteBuffer) {
		frames.incrementAndGet()
	}

	@Test
	fun losingTheMiddleStillEndsWhenThePlaylistOverstatesTheLength() {
		play(missingMiddle = true)
		assertTrue(MIDDLE in requests && LAST in requests, requests.toString())
		assertTrue("core:stream/media-absent" in warnings, warnings.toString())
	}

	@Test
	fun damagedPicturesWarnOnceAndPlaybackContinues() {
		play(missingMiddle = false)
		assertEquals(listOf("core:media/decode-skip"), warnings.toList())
		assertTrue(frames.get() > framesAtWarning.get())
	}

	private fun play(missingMiddle: Boolean) =
		runBlocking {
			assumeLibMpv()
			val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
			server.createContext("/") { exchange -> serve(exchange, missingMiddle) }
			server.start()
			val engine = MpvVideoBackend()
			val player = ComposedPlayer(backend = engine, storage = InMemoryStorage())
			try {
				player.on(CoreEvents.Warning) {
					framesAtWarning.set(frames.get())
					warnings += it.code
				}
				player.on(CoreEvents.Error) { outcomes += "${it.code} ${it.message}" }
				player.on(CoreEvents.Ended) { outcomes += "ended" }
				player.setup()
				engine.videoFrameSink(this@MpvPlaybackFaultTest)
				engine.mute()
				engine.load("http://127.0.0.1:${server.address.port}$PLAYLIST", LoadOptions(autoplay = true))
				awaitUpTo(FINISH_MS) { outcomes.isNotEmpty() }
				assertEquals(listOf("ended"), outcomes.toList(), "$requests $warnings, frames=${frames.get()}")
				if (missingMiddle) assertTrue(endsShort(engine.currentTime(), engine.duration()), engine.duration().toString())
			} finally {
				server.stop(0)
				player.dispose()
				engine.release()
			}
		}

	private fun serve(
		exchange: HttpExchange,
		missingMiddle: Boolean,
	) {
		val path = exchange.requestURI.path
		requests += path
		val body =
			when (path) {
				PLAYLIST -> playlist(if (missingMiddle) 4 else 2)
				MIDDLE -> if (missingMiddle) null else segment(path)
				FIRST -> segment(path).also { if (!missingMiddle) damage(it) }
				LAST -> segment(path)
				else -> null
			}
		if (body == null) {
			exchange.sendResponseHeaders(404, -1)
			exchange.close()
			return
		}
		exchange.sendResponseHeaders(200, body.size.toLong())
		exchange.responseBody.use { it.write(body) }
	}

	private fun playlist(lastSeconds: Int): ByteArray =
		(
			"#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:4\n#EXT-X-MEDIA-SEQUENCE:0\n" +
				"#EXTINF:2,\n$FIRST\n#EXTINF:2,\n$MIDDLE\n#EXTINF:$lastSeconds,\n$LAST\n#EXT-X-ENDLIST\n"
		).encodeToByteArray()

	private fun segment(path: String): ByteArray = File("src/appleTest/streams$path").readBytes()

	// Hide only the first segment's H.264 picture parameter set. The next keyframe supplies a good one.
	private fun damage(bytes: ByteArray) {
		val prefix = byteArrayOf(0, 0, 1, 0x68)
		val start = (0..bytes.size - prefix.size).first { index -> prefix.indices.all { bytes[index + it] == prefix[it] } }
		bytes[start + prefix.lastIndex] = 0x0c
	}
}
