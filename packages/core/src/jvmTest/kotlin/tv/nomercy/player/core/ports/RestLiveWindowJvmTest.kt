// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RestLiveWindowJvmTest : RestPlaybackJvmTest() {
	private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
	private val requests = CopyOnWriteArrayList<String>()
	private val manifests = CopyOnWriteArrayList<String>()
	private val key = ByteArray(16) { it.toByte() }

	@Volatile private var playlist = ""

	@AfterTest
	fun stopServing() {
		server.stop(0)
	}

	// live/growth
	@Test
	fun newSegmentsPlayWithoutReopeningTheItem() {
		start()
		playlist = window(12)
		expect("never played the extension") { engine.currentTime() > 6.3 && screen.frame.red > 180 }
		assertTrue(engine.isLive())
		assertEquals(1, manifests.size)
		assertTrue("part6.ts" in requests)
	}

	// live/finish
	@Test
	fun aClosedBroadcastHasAFiniteDurationAndEndsOnce() {
		val ends = AtomicInteger()
		engine.on(CanonicalBackendEvent.ENDED) { ends.incrementAndGet() }
		start()
		playlist = window(7, ended = true)
		expect("broadcast did not end") { ends.get() > 0 }
		assertEquals(false, engine.isLive())
		assertEquals(7.0, engine.duration(), 0.15)
		assertEquals(1, ends.get())
	}

	// live/final-window
	@Test
	fun aViewerBehindTheEdgeCanSeekPastTheOldBufferAfterClosing() {
		start()
		val previous = engine.buffered()
		engine.pause()
		playlist = window(12, ended = true)
		expect("window did not close") { !engine.isLive() }
		assertTrue(previous < 9.0)
		engine.currentTime(9.0)
		runBlocking { withTimeout(2_000) { engine.play() } }
		expect("no decoded picture at the seek destination", budget = 2_500) {
			val position = engine.property("time-pos")?.toDoubleOrNull() ?: 0.0
			position in 9.1..10.5 && screen.frame.white > 1_000
		}
	}

	// live/clear-to-encrypted
	@Test
	fun theFirstEncryptedUpdateFetchesTheKeyAndPlaysTheNewPicture() {
		start()
		for (index in 6 until 12) {
			val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
			val vector = ByteBuffer.allocate(16).putInt(12, index).array()
			cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(vector))
			val part = file("part$index.ts")
			part.writeBytes(cipher.doFinal(part.readBytes()))
		}
		playlist = window(12, encrypted = true)
		expect("key was never requested") { "key.bin" in requests }
		expect("no decoded video after encryption") { engine.currentTime() > 6.5 && screen.frame.red > 180 }
	}

	private fun start() {
		generate(
			source("color=blue:s=160x90:r=10:d=6"),
			source("color=red:s=160x90:r=10:d=3"),
			source("color=white:s=160x90:r=10:d=3"),
			listOf("-filter_complex", "[0:v][1:v][2:v]concat=n=3:v=1:a=0"),
			listOf("-c:v", "libx264", "-g", "10", "-bf", "0"),
			listOf("-hls_time", "1", "-hls_list_size", "0", "part.m3u8"),
		)
		playlist = window(6)
		server.createContext("/") { exchange ->
			val name = exchange.requestURI.path.removePrefix("/")
			requests += name
			val bytes =
				when (name) {
					"live.m3u8" -> playlist.encodeToByteArray()
					"key.bin" -> key
					else -> file(checkNotNull(SEGMENT.matchEntire(name)).value).readBytes()
				}
			exchange.sendResponseHeaders(200, bytes.size.toLong())
			exchange.responseBody.use { it.write(bytes) }
		}
		server.start()
		engine.on(CanonicalBackendEvent.MANIFEST_LOADED) { manifests += it.toString() }
		play("http://127.0.0.1:${server.address.port}/live.m3u8")
		expect("initial live picture") { engine.isLive() && screen.frame.blue > 180 }
	}

	private fun window(
		count: Int,
		ended: Boolean = false,
		encrypted: Boolean = false,
	): String =
		buildString {
			appendLine("#EXTM3U")
			appendLine("#EXT-X-TARGETDURATION:1")
			appendLine("#EXT-X-PLAYLIST-TYPE:EVENT")
			repeat(count) { index ->
				if (encrypted && index == 6) appendLine("#EXT-X-KEY:METHOD=AES-128,URI=\"key.bin\"")
				appendLine("#EXTINF:1,")
				appendLine("part$index.ts")
			}
			if (ended) appendLine("#EXT-X-ENDLIST")
		}

	private companion object {
		val SEGMENT = Regex("part[0-9]+[.]ts")
	}
}
