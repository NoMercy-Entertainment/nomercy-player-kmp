// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import com.sun.net.httpserver.Headers
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import tv.nomercy.player.core.ports.engines.MpvVideoEngineProvider
import java.net.InetSocketAddress
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

// The real engine against a real server: only what arrives on the wire counts.
class MpvHeaderFieldsTest {
	@Test
	fun theHeadersOfALoadReachTheServerAsTheyWereGiven() {
		val reason: String? = MpvVideoEngineProvider.whyUnavailable()
		if (reason != null) return println("SKIPPED: libmpv unavailable — $reason")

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
								"Authorization" to "Bearer made-up-test-token",
								"Accept" to "video/mp4, video/webm",
							),
					),
				)
			}

			val first: Headers = assertNotNull(received.poll(WAIT_SECONDS, TimeUnit.SECONDS), "no request arrived")
			assertEquals("Bearer made-up-test-token", first.getFirst("Authorization"))
			assertEquals("video/mp4, video/webm", first.getFirst("Accept"))
		} finally {
			engine.release()
			server.stop(0)
		}
	}

	private companion object {
		const val WAIT_SECONDS: Long = 15L
	}
}
