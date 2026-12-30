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
import kotlinx.coroutines.withTimeout
import tv.nomercy.player.core.device.ReasonCode
import tv.nomercy.player.core.ports.engines.VideoEngines
import java.io.File
import java.net.InetSocketAddress
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

internal class LocalPlaylist : AutoCloseable {
	private val folder =
		listOf(File("src/appleTest/streams"), File("packages/core/src/appleTest/streams"))
			.first { it.resolve("vod.m3u8").isFile }
	val movie = folder.resolve("vod.m3u8").readText()
	val requests = CopyOnWriteArrayList<String>()
	val failures = CopyOnWriteArrayList<EngineFailure>()
	val playSignal = CountDownLatch(1)
	val engine = assertIs<MpvVideoBackend>(VideoEngines.createFor(codec = null, requested = null))
	private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
	private val base = "http://127.0.0.1:${server.address.port}"
	private val segments = movie.lines().filter { it.endsWith(".ts") }.associateWith { folder.resolve(it).readBytes() }
	private val resources = ConcurrentHashMap<String, ByteArray>()

	@Volatile var redirect: String? = null

	init {
		serve(MOVIE, movie)
		engine.mute()
		engine.on(CanonicalBackendEvent.PLAYING) { playSignal.countDown() }
		engine.on(CanonicalBackendEvent.ERROR) { if (it is EngineFailure) failures += it }
		server.createContext("/") { exchange -> exchange.use(::respond) }
		server.start()
	}

	private fun respond(exchange: HttpExchange) {
		val path = exchange.requestURI.path
		requests += path
		val destination = redirect
		if (path == "/entry.m3u8" && destination != null) {
			exchange.responseHeaders.add("Location", base + destination)
			exchange.sendResponseHeaders(302, -1)
			return
		}
		val bytes = resources[path] ?: segments[path.substringAfterLast('/')]
		if (bytes == null) {
			exchange.sendResponseHeaders(404, -1)
			return
		}
		val type =
			when {
				path.endsWith(".m3u8") -> "application/vnd.apple.mpegurl"
				path.endsWith(".ts") -> "video/mp2t"
				path.endsWith(".bin") -> "application/octet-stream"
				else -> null
			}
		if (type != null) exchange.responseHeaders.add("Content-Type", type)
		exchange.sendResponseHeaders(200, bytes.size.toLong())
		// Give the engine a poll while the unsupported format is still unknown.
		if (path.endsWith(".bin")) playSignal.await(2, TimeUnit.SECONDS)
		exchange.responseBody.write(bytes)
	}

	fun serve(
		path: String,
		body: String,
	) {
		resources[path] = body.toByteArray()
	}

	fun serveEncoded(
		path: String,
		body: String,
	) {
		resources[path] = Base64.getDecoder().decode(body)
	}

	fun live(): String = movie.lines().filterNot { "PLAYLIST-TYPE" in it || "ENDLIST" in it }.joinToString("\n")

	suspend fun open(
		path: String = MOVIE,
		options: LoadOptions = LoadOptions(autoplay = true),
	) {
		engine.load(base + path, options)
	}

	suspend fun expectPlayback() {
		awaitUpTo(8_000) { engine.currentTime() > 0.1 || failures.isNotEmpty() }
		assertTrue(failures.isEmpty(), "Engine failures $failures for $requests")
		assertTrue(engine.currentTime() > 0.1, "Playback never advanced for $requests")
	}

	override fun close() {
		engine.release()
		server.stop(0)
	}

	companion object {
		const val MOVIE = "/movie.m3u8"
	}
}

internal fun playlistTest(check: suspend LocalPlaylist.() -> Unit) {
	runBlocking {
		withTimeout(20_000) {
			LocalPlaylist().use { it.check() }
		}
	}
}

class KnownPlaylistJvmTest {
	// start/choose-engine
	@Test
	fun thePlatformEngineChosenForTheVideoOpensItsPlaylist() =
		playlistTest {
			open()
			expectPlayback()
			assertEquals(30.0, engine.duration(), 0.1)
			assertTrue(requests.any { it.endsWith(".ts") })
		}

	// start/redirect-base
	@Test
	fun relativeChildrenComeFromTheRedirectedFolder() =
		playlistTest {
			redirect = "/moved/master.m3u8"
			serve(requireNotNull(redirect), "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=200000\nchild.m3u8\n")
			serve("/moved/child.m3u8", movie)
			open("/entry.m3u8")
			expectPlayback()
			assertTrue("/moved/child.m3u8" in requests)
			assertFalse("/child.m3u8" in requests, requests.toString())
			assertTrue(requests.any { it.startsWith("/moved/seg") })
		}

	// start/query-variables
	@Test
	fun aPlaylistVariableFromTheUrlSelectsTheChildBeforeFetchingIt() =
		playlistTest {
			val master = "#EXTM3U\n#EXT-X-VERSION:11\n#EXT-X-DEFINE:QUERYPARAM=\"edition\"\n"
			serve("/master.m3u8", master + "#EXT-X-STREAM-INF:BANDWIDTH=200000\n{\$edition}.m3u8\n")
			open("/master.m3u8?edition=movie")
			expectPlayback()
			assertTrue(LocalPlaylist.MOVIE in requests)
			assertFalse(requests.any { "edition" in it })
		}

	// start/unsupported-codec
	@Test
	fun aMixedPlaylistPlaysTheSupportedVideoAndSkipsTheUnknownCodec() =
		playlistTest {
			val unknown = "#EXT-X-STREAM-INF:BANDWIDTH=800000,CODECS=\"zzzz.1\"\n/unknown.m3u8\n"
			val known = "#EXT-X-STREAM-INF:BANDWIDTH=200000,CODECS=\"avc1.42e01e,mp4a.40.2\"\n"
			serve("/master.m3u8", "#EXTM3U\n$unknown$known${LocalPlaylist.MOVIE}\n")
			open("/master.m3u8")
			expectPlayback()
			assertTrue(LocalPlaylist.MOVIE in requests)
			assertFalse("/unknown.m3u8" in requests, requests.toString())
		}

	// start/bad-type
	@Test
	fun unsupportedMediaReportsAReasonBeforePlayback() =
		playlistTest {
			serve("/unknown.bin", "This is no media file.")
			open("/unknown.bin")
			awaitUpTo(8_000) { failures.isNotEmpty() }
			assertEquals(ReasonCode.CONTAINER_UNSUPPORTED, failures.singleOrNull()?.reason, failures.toString())
			assertEquals(1L, playSignal.count, "The engine announced playing for an unsupported format")
		}

	// start/no-init
	@Test
	fun aMissingInitializationSegmentReportsTheMissingResource() =
		playlistTest {
			val header = "#EXTM3U\n#EXT-X-VERSION:7\n#EXT-X-TARGETDURATION:2\n#EXT-X-MAP:URI=\"init.mp4\"\n"
			val fragment =
				"AAAAZG1vb2YAAAAQbWZoZAAAAAAAAAABAAAATHRyYWYAAAAcdGZoZAACADgAAAABAAAEAAAAAAYCAAAAAAAA" +
					"FHRmZHQBAAAAAAAAAAAAAAAAAAAUdHJ1bgAAAAEAAAACAAAAbAAAABRtZGF0IRAEYIwcIRAEYIwc"
			serveEncoded("/part.m4s", fragment)
			serve("/broken.m3u8", header + "#EXTINF:0.043,\npart.m4s\n#EXT-X-ENDLIST\n")
			open("/broken.m3u8")
			awaitUpTo(8_000) { failures.isNotEmpty() }
			assertTrue("/init.mp4" in requests, requests.toString())
			assertEquals(404, failures.singleOrNull()?.httpStatus, "Failures $failures for $requests")
		}

	// start/opus
	@Test
	fun anOpusFileOpensWithoutAContentType() =
		playlistTest {
			// A short Ogg stream encoded from stereo silence at 48 kHz.
			val silence =
				"T2dnUwACAAAAAAAAAAAAAAAAAAAAABzVxfcBE09wdXNIZWFkAQI4AYC7AAAAAABPZ2dTAAAAAAAAAAAAAAAAAAABAAAASZW+VAEu" +
					"T3B1c1RhZ3MGAAAAZmZtcGVnAQAAABQAAABlbmNvZGVyPUxhdmMgbGlib3B1c09nZ1MABDghAAAAAAAAAAAAAAIAAACT+XcjCQMDAwMD" +
					"AwMDA/z//vz//vz//vz//vz//vz//vz//vz//vz//g=="
			serveEncoded("/clip.opus", silence)
			open("/clip.opus", LoadOptions())
			awaitUpTo(8_000) { engine.audioTracks().isNotEmpty() || failures.isNotEmpty() }
			assertEquals("opus", engine.property("audio-codec-name"), failures.toString())
			assertTrue(engine.audioTracks().isNotEmpty())
		}
}
