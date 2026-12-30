// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class KnownByteRangeJvmTest {
	// access-and-input/bad-range
	@Test
	fun aReadBeyondTheFileFailsWithoutAskingForTheSameBytesAgain() {
		val ranges = ConcurrentLinkedQueue<String>()
		val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
		server.createContext("/film") { exchange ->
			exchange.use {
				ranges.add(exchange.requestHeaders.getFirst("Range").orEmpty())
				exchange.responseHeaders.add("Content-Range", "bytes */16")
				exchange.sendResponseHeaders(416, -1)
			}
		}
		server.start()
		try {
			val url = "http://127.0.0.1:${server.address.port}/film"
			assertNull(readSourceBytes(url, emptyMap(), from = 20L, length = 4))
			assertEquals(listOf("bytes=20-23"), ranges.toList())
		} finally {
			server.stop(0)
		}
	}
}
