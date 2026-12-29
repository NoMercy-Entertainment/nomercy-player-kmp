// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import com.sun.net.httpserver.Headers
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import java.net.InetSocketAddress
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

// The real engine against a real server: only what arrives on the wire counts.
class MpvHeaderFieldsTest {
	@Test
	fun theHeadersOfALoadReachTheServerAsTheyWereGiven() {
		assumeLibMpv()

		val received = LinkedBlockingQueue<Headers>()
		val server: HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
		server.createContext("/") { exchange ->
			received.put(exchange.requestHeaders)
			exchange.sendResponseHeaders(404, -1)
			exchange.close()
		}
		server.start()

		val engine = MpvVideoBackend()
		try {
			runBlocking {
				engine.load(
					"http://127.0.0.1:${server.address.port}/a.mkv",
					LoadOptions(
						headers =
							linkedMapOf(
								AUTHORIZATION to TOKEN,
								"Accept" to "video/mp4, video/webm",
							),
					),
				)
			}

			val first: Headers = assertNotNull(received.poll(WAIT_SECONDS, TimeUnit.SECONDS), "no request arrived")
			assertEquals(TOKEN, first.getFirst(AUTHORIZATION))
			assertEquals("video/mp4, video/webm", first.getFirst("Accept"))
		} finally {
			engine.release()
			server.stop(0)
		}
	}

	@Test
	fun aVariantOnAnotherPortIsAskedWithoutTheTokenOfTheMaster() {
		val atStranger = LinkedBlockingQueue<Headers>()
		val stranger: HttpServer = serving(atStranger) { it.answer(ENDED) }
		val atMaster = LinkedBlockingQueue<Headers>()
		val master: HttpServer =
			serving(atMaster) { it.answer("#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1\n${addressOf(stranger)}\n") }

		watching(master, stranger) {
			assertEquals(TOKEN, assertNotNull(atMaster.next()).getFirst(AUTHORIZATION))
			assertNull(assertNotNull(atStranger.next()).getFirst(AUTHORIZATION))
		}
	}

	@Test
	fun aRedirectedPlaylistDoesNotTakeTheTokenToAnotherPort() {
		val atStranger = LinkedBlockingQueue<Headers>()
		val stranger: HttpServer = serving(atStranger) { it.answer(ENDED) }
		val atMaster = LinkedBlockingQueue<Headers>()
		val master: HttpServer =
			serving(atMaster) { exchange ->
				exchange.responseHeaders.add("Location", addressOf(stranger))
				exchange.sendResponseHeaders(FOUND, -1)
				exchange.close()
			}

		watching(master, stranger) {
			assertEquals(TOKEN, assertNotNull(atMaster.next()).getFirst(AUTHORIZATION))
			assertNull(assertNotNull(atStranger.next()).getFirst(AUTHORIZATION))
		}
	}

	private fun watching(
		master: HttpServer,
		stranger: HttpServer,
		check: () -> Unit,
	) {
		val playlist = MpvOpenPlaylist {}
		val onlyMaster =
			HeaderGate { url, carried -> if (url.startsWith(originOf(master))) carried else emptyMap() }
		try {
			playlist.watch(addressOf(master), mapOf(AUTHORIZATION to TOKEN), onlyMaster)
			check()
		} finally {
			playlist.close()
			master.stop(0)
			stranger.stop(0)
		}
	}

	private fun serving(
		received: LinkedBlockingQueue<Headers>,
		handle: (HttpExchange) -> Unit,
	): HttpServer {
		val server: HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
		server.createContext("/") { exchange ->
			received.put(exchange.requestHeaders)
			handle(exchange)
		}
		server.start()

		return server
	}

	private fun HttpExchange.answer(text: String) {
		val body: ByteArray = text.toByteArray()
		sendResponseHeaders(OK, body.size.toLong())
		responseBody.use { it.write(body) }
	}

	private fun LinkedBlockingQueue<Headers>.next(): Headers? = poll(WAIT_SECONDS, TimeUnit.SECONDS)

	private fun originOf(server: HttpServer): String = "http://127.0.0.1:${server.address.port}/"

	private fun addressOf(server: HttpServer): String = "${originOf(server)}a.m3u8"

	private companion object {
		const val WAIT_SECONDS: Long = 15L
		const val OK: Int = 200
		const val FOUND: Int = 302
		const val AUTHORIZATION: String = "Authorization"
		const val TOKEN: String = "Bearer made-up-test-token"
		const val ENDED: String = "#EXTM3U\n#EXTINF:6,\na.ts\n#EXT-X-ENDLIST\n"
	}
}
