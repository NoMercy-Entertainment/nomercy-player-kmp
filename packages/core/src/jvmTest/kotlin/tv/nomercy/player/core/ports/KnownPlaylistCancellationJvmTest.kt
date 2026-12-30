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
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.SocketTimeoutException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class KnownPlaylistCancellationJvmTest {
	private val loopback = InetAddress.getByName("127.0.0.1")
	private val window = listOf("#EXTM3U", "#EXT-X-TARGETDURATION:1", "#EXTINF:1,", "piece.ts")

	private fun pendingRequest(): ServerSocket = ServerSocket(0, 1, loopback).apply { soTimeout = 8_000 }

	private fun ServerSocket.address(path: String): String = "http://127.0.0.1:$localPort/$path"

	private fun Socket.readRequest(): String {
		soTimeout = 2_000
		val reader = getInputStream().bufferedReader()
		val request = requireNotNull(reader.readLine())
		generateSequence { reader.readLine() }.first { it.isEmpty() }
		return request.substringAfter("GET ").substringBefore(" HTTP")
	}

	private fun Socket.wasCanceled(): Boolean =
		try {
			getInputStream().read() == -1
		} catch (_: SocketTimeoutException) {
			false
		} catch (_: SocketException) {
			// The client can reset the connection instead of closing it gracefully.
			true
		}

	// lifetime/refresh-cancel
	@Test
	fun switchingPlaylistsClosesTheOutstandingRefreshOfTheOldOne() =
		runBlocking {
			val playlist = MpvOpenPlaylist {}
			try {
				pendingRequest().use { server ->
					val old = MpvAddress(server.address("live.m3u8"), window)
					val next = MpvAddress(server.address("film.m3u8"), window + "#EXT-X-ENDLIST")
					assertEquals(true, playlist.watch(old, LoadOptions()))
					server.accept().use { request ->
						assertEquals("/live.m3u8", request.readRequest())
						assertEquals(true, playlist.watch(next, LoadOptions()))
						assertTrue(request.wasCanceled(), "The old refresh still waited for a response")
					}
				}
			} finally {
				playlist.close()
			}
		}

	private fun encryptedFilm(key: String): HttpServer {
		val server = HttpServer.create(InetSocketAddress(loopback, 0), 0)
		val playlist = window.toMutableList()
		playlist.add(2, "#EXT-X-KEY:METHOD=AES-128,URI=\"$key\"")
		val body = (playlist + "#EXT-X-ENDLIST").joinToString("\n", postfix = "\n").encodeToByteArray()
		server.createContext("/film.m3u8") { exchange ->
			exchange.sendResponseHeaders(200, body.size.toLong())
			exchange.responseBody.use { it.write(body) }
		}
		server.start()
		return server
	}

	// lifetime/abort-key
	@Test
	fun stoppingAnEncryptedSegmentCancelsItsPendingKeyDownload() =
		runBlocking {
			pendingRequest().use { keys ->
				val engine = MpvVideoBackend()
				val film = encryptedFilm(keys.address("piece.key"))
				try {
					engine.mute()
					engine.load("http://127.0.0.1:${film.address.port}/film.m3u8", LoadOptions(autoplay = true))
					keys.accept().use { request ->
						assertEquals("/piece.key", request.readRequest())
						engine.stop()
						assertTrue(request.wasCanceled(), "The key download outlived its segment")
					}
				} finally {
					film.stop(0)
					engine.release()
				}
			}
		}
}
