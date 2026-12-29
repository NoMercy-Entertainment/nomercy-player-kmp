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
import tv.nomercy.player.core.natives.libmpv.LibMpv
import tv.nomercy.player.core.ports.engines.MpvVideoEngineProvider
import java.io.File
import java.net.InetSocketAddress
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * libmpv against playlists served here, cut from one HLS stream.
 *
 * `-Dnomercy.mpv.live=<dir holding vod.m3u8 and its segments>`; skipped without it or without libmpv.
 */
class MpvLiveStreamTest {
	private var server: HttpServer? = null
	private var backend: MpvVideoBackend? = null

	@Volatile private var playlist: String = ""

	@AfterTest
	fun close() {
		backend?.release()
		server?.stop(0)
	}

	@Test
	fun aSlidingWindowIsLiveUntilItEnds() {
		val film: File = stream() ?: return
		playlist = cut(film, type = "", ended = false)
		val engine: MpvVideoBackend = playing(film)

		assertTrue(within(SECONDS) { engine.isLive() }, "a window without an end is live")

		playlist = cut(film, type = "", ended = true)

		assertTrue(within(SECONDS) { !engine.isLive() }, "an ended window is not live")
	}

	@Test
	fun aGrowingPlaylistIsOpen() {
		val film: File = stream() ?: return
		playlist = cut(film, type = "EVENT", ended = false)

		val engine: MpvVideoBackend = playing(film)

		assertTrue(within(SECONDS) { engine.isLive() })
	}

	@Test
	fun aLiveStreamBuffersAsFarAheadAsAsked() {
		val film: File = stream() ?: return
		playlist = cut(film, type = "EVENT", ended = false)
		val engine: MpvVideoBackend = playing(film)

		assertTrue(within(SECONDS) { engine.property("cache-secs")?.toDoubleOrNull() == 12.0 })
	}

	@Test
	fun aFilmIsNeverLive() {
		val film: File = stream() ?: return
		playlist = film.resolve("vod.m3u8").readText()
		val said: MutableList<Boolean> = mutableListOf()

		val engine: MpvVideoBackend = playing(film) { said += it }

		assertTrue(within(SECONDS) { engine.duration() > 0.0 })
		within(SETTLE_SECONDS) { engine.isLive() }
		assertEquals(emptyList(), said)
	}

	private fun stream(): File? {
		val reason: String? = MpvVideoEngineProvider.whyUnavailable()
		val folder: String? = System.getProperty("nomercy.mpv.live")
		if (reason != null || folder == null) {
			println("SKIPPED: ${LibMpv.SONAME} or -Dnomercy.mpv.live missing — $reason")
			return null
		}

		return File(folder)
	}

	// The first six segments, as a server that is still writing would offer them.
	private fun cut(
		film: File,
		type: String,
		ended: Boolean,
	): String {
		val lines: List<String> = film.resolve("vod.m3u8").readLines()
		val head: List<String> = lines.takeWhile { !it.startsWith("#EXTINF") }.filterNot { "PLAYLIST-TYPE" in it }
		val body: List<String> = lines.drop(lines.indexOfFirst { it.startsWith("#EXTINF") }).take(OPEN_SEGMENTS * 2)
		val kind: List<String> = if (type.isEmpty()) emptyList() else listOf("#EXT-X-PLAYLIST-TYPE:$type")
		val end: List<String> = if (ended) listOf("#EXT-X-ENDLIST") else emptyList()

		return (head + kind + body + end).joinToString("\n", postfix = "\n")
	}

	private fun playing(
		film: File,
		heard: (Boolean) -> Unit = {},
	): MpvVideoBackend {
		val local: HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
		local.createContext("/") { exchange ->
			val name: String = exchange.requestURI.path.removePrefix("/")
			val body: ByteArray =
				if (name == "live.m3u8") playlist.toByteArray() else film.resolve(name).readBytes()
			exchange.sendResponseHeaders(OK, body.size.toLong())
			exchange.responseBody.use { it.write(body) }
		}
		local.start()
		server = local

		val engine = MpvVideoBackend()
		backend = engine
		engine.on(CanonicalBackendEvent.LIVE) { heard(engine.isLive()) }
		runBlocking {
			engine.load("http://127.0.0.1:${local.address.port}/live.m3u8", LoadOptions(autoplay = true))
		}

		return engine
	}

	private fun within(
		seconds: Int,
		done: () -> Boolean,
	): Boolean {
		val until: Long = System.nanoTime() + seconds * NANOS
		while (System.nanoTime() < until) {
			if (done()) return true
			Thread.sleep(PAUSE_MILLIS)
		}

		return false
	}

	private companion object {
		private const val OPEN_SEGMENTS = 6
		private const val SECONDS = 12
		private const val SETTLE_SECONDS = 3
		private const val PAUSE_MILLIS = 100L
		private const val NANOS = 1_000_000_000L
		private const val OK = 200
	}
}
