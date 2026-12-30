// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.IvParameterSpec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RestEncryptedMediaJvmTest {
	@get:Rule
	val folder = TemporaryFolder()

	private val keys = KeyGenerator.getInstance("AES").apply { init(128) }
	private val media = keys.generateKey()
	private val files = mutableMapOf<String, ByteArray>()
	private val requests = ConcurrentLinkedQueue<String>()
	private val vector = ByteArray(16)

	// protection/encrypted-media
	@Test
	fun aValidKeyRendersTheEncryptedWhiteSegment() {
		generateVideo()
		play(fullPlaylist(clearMap()))
	}

	// protection/separate-init-key
	@Test
	fun differentKeysOpenTheInitializationAndThePicture() {
		generateVideo()
		val initialization = keys.generateKey()
		files["init.mp4"] = encrypt("init.mp4", initialization)
		val map = keyTag("init.key", initialization) + MAP
		play(fullPlaylist(map))
		assertTrue("init.key" in requests)
	}

	// protection/part-key
	@Test
	fun aPartialSegmentUsesItsOwnKeyBeforeTheFullSegmentExists() {
		generateVideo(blackSeconds = 3)
		val previous = keys.generateKey()
		val playlist =
			buildString {
				append(HEADER, "#EXT-X-SERVER-CONTROL:PART-HOLD-BACK=3.0\n")
				append("#EXT-X-PART-INF:PART-TARGET=1.0\n", clearMap())
				append(keyTag("previous.key", previous))
				repeat(3) { index ->
					val name = "frame$index.m4s"
					files[name] = encrypt(name, previous)
					append("#EXTINF:1.0,\n$name\n")
				}
				files["part.m4s"] = encrypt("frame3.m4s", media)
				append(keyTag(MEDIA_KEY, media))
				append("#EXT-X-PART:DURATION=1.0,URI=\"part.m4s\",INDEPENDENT=YES\n")
				append("#EXT-X-PRELOAD-HINT:TYPE=PART,URI=\"next.m4s\"\n")
			}
		play(playlist)
		assertTrue("part.m4s" in requests)
	}

	private fun generateVideo(blackSeconds: Int = 0) {
		val source = "color=white:size=96x64:rate=10:duration=${blackSeconds + 1}"
		val filter = "drawbox=color=black:t=fill:enable='lt(t,$blackSeconds)'"
		val input = listOf("ffmpeg", "-nostdin", "-loglevel", "error", "-f", "lavfi", "-i", source)
		val video = listOf("-vf", filter, "-c:v", "libx264", "-g", "10", "-bf", "0", "-threads", "1")
		val output = listOf("-f", "hls", "-hls_time", "1", "-hls_segment_type", "fmp4", "frame.m3u8")
		val encoder =
			ProcessBuilder(input + video + output)
				.directory(folder.root)
				.redirectError(ProcessBuilder.Redirect.INHERIT)
				.start()
		try {
			assertTrue(encoder.waitFor(15, TimeUnit.SECONDS), "video generation timed out")
			assertEquals(0, encoder.exitValue(), "could not generate the test stream")
		} finally {
			encoder.destroyForcibly()
		}
	}

	private fun clearMap(): String {
		files["init.mp4"] = folder.root.resolve("init.mp4").readBytes()
		return MAP
	}

	private fun fullPlaylist(map: String): String {
		files["frame0.m4s"] = encrypt("frame0.m4s", media)
		return HEADER + map + keyTag(MEDIA_KEY, media) + "#EXTINF:1.0,\nframe0.m4s\n#EXT-X-ENDLIST\n"
	}

	private fun keyTag(
		name: String,
		key: SecretKey,
	): String {
		files[name] = key.encoded
		return "#EXT-X-KEY:METHOD=AES-128,URI=\"$name\",IV=0x00000000000000000000000000000000\n"
	}

	private fun encrypt(
		name: String,
		key: SecretKey,
	): ByteArray {
		val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
		cipher.init(Cipher.ENCRYPT_MODE, key, IvParameterSpec(vector))
		return cipher.doFinal(folder.root.resolve(name).readBytes())
	}

	private fun play(playlist: String) {
		files["film.m3u8"] = playlist.encodeToByteArray()
		val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
		server.createContext("/") { exchange ->
			val name = exchange.requestURI.path.removePrefix("/")
			requests.add(name)
			val bytes = files[name]
			if (bytes == null) {
				exchange.sendResponseHeaders(404, -1)
				exchange.close()
			} else {
				exchange.sendResponseHeaders(200, bytes.size.toLong())
				exchange.responseBody.use { it.write(bytes) }
			}
		}
		server.start()
		try {
			render("http://127.0.0.1:${server.address.port}/film.m3u8")
		} finally {
			server.stop(0)
		}
		assertTrue(MEDIA_KEY in requests)
	}

	private fun render(address: String) =
		runBlocking {
			val engine = MpvVideoBackend()
			val sink = WhiteFrame()
			try {
				engine.mute()
				engine.videoFrameSink(sink)
				withTimeout(10_000L) { engine.load(address, LoadOptions(autoplay = true)) }
				val rendered = withTimeoutOrNull(12_000L) { sink.white.await() }
				assertEquals(Unit, rendered, "no white picture, requested ${requests.distinct()}")
			} finally {
				engine.release()
			}
		}

	private class WhiteFrame : VideoFrameSink {
		val white = CompletableDeferred<Unit>()

		override fun format(
			width: Int,
			height: Int,
		) = Unit

		override fun display(picture: ByteBuffer) {
			val middle = picture.limit() / 2
			if ((0..2).all { channel -> (picture.get(middle + channel).toInt() and 255) > 220 }) {
				white.complete(Unit)
			}
		}
	}

	private companion object {
		const val HEADER = "#EXTM3U\n#EXT-X-VERSION:9\n#EXT-X-TARGETDURATION:1\n"
		const val MAP = "#EXT-X-MAP:URI=\"init.mp4\"\n"
		const val MEDIA_KEY = "media.key"
	}
}
