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
import kotlinx.coroutines.withTimeoutOrNull
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class KnownLivePlaylistJvmTest {
	// live/empty-start
	@Test
	fun anEmptyBroadcastKeepsRefreshingUntilTheFirstSegmentAppears() {
		val requests = AtomicInteger()
		val available = CompletableDeferred<Unit>()
		val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
		server.createContext("/channel.m3u8") { exchange ->
			val segment = if (requests.incrementAndGet() >= FIRST_AVAILABLE) "#EXTINF:1.0,\nfirst.ts\n" else ""
			val body = "#EXTM3U\n#EXT-X-TARGETDURATION:1\n#EXT-X-MEDIA-SEQUENCE:0\n$segment".toByteArray()
			exchange.sendResponseHeaders(HTTP_OK, body.size.toLong())
			exchange.responseBody.use { it.write(body) }
		}
		server.start()
		val playlist = MpvOpenPlaylist { if (requests.get() >= FIRST_AVAILABLE) available.complete(Unit) }
		try {
			val source = MpvAddress("http://127.0.0.1:${server.address.port}/channel.m3u8")
			runBlocking {
				assertEquals(true, playlist.watch(source, LoadOptions()))
				val opened = withTimeoutOrNull(REFRESH_TIMEOUT_MS) { available.await() }
				assertTrue(opened != null && playlist.isOpen, "First segment unavailable. Request count: ${requests.get()}")
			}
		} finally {
			playlist.close()
			server.stop(0)
		}
	}

	private companion object {
		const val HTTP_OK = 200
		const val FIRST_AVAILABLE = 3
		const val REFRESH_TIMEOUT_MS = 6_000L
	}
}
