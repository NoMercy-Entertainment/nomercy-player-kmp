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
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

internal class RestStream(
	private val root: File,
	private val missing: String? = null,
	private val delayed: String? = null,
	private val temporary: String? = null,
) : AutoCloseable {
	private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
	private val gate = CountDownLatch(1)
	val requests = CopyOnWriteArrayList<String>()
	val address = "http://127.0.0.1:${server.address.port}"

	init {
		server.createContext("/") { exchange -> exchange.use { serve(it) } }
		server.start()
	}

	private fun serve(exchange: HttpExchange) {
		val name = exchange.requestURI.path.removePrefix("/")
		val file = root.resolve(name)
		val first = name !in requests
		requests += name
		when {
			file.parentFile != root || name == missing || !file.isFile -> exchange.sendResponseHeaders(404, -1)
			name == temporary && first -> exchange.sendResponseHeaders(503, -1)
			name == delayed && !gate.await(15, TimeUnit.SECONDS) -> exchange.sendResponseHeaders(504, -1)
			else -> {
				exchange.sendResponseHeaders(200, file.length())
				file.inputStream().use { source -> source.copyTo(exchange.responseBody) }
			}
		}
	}

	fun resume() = gate.countDown()

	override fun close() {
		resume()
		server.stop(0)
	}
}

internal fun RestPlayback.segments() {
	val source = movie()
	generate(
		"film.m3u8",
		"-i",
		source.absolutePath,
		"-c",
		"copy",
		"-hls_time",
		"1",
		"-hls_list_size",
		"0",
	)
}

internal suspend fun RestPlayback.startStream(
	stream: RestStream,
	playing: Boolean = true,
) {
	engine.load("${stream.address}/film.m3u8", LoadOptions(autoplay = playing))
	expect("opening segment ${stream.requests}") { 0 in frames }
}

internal val shortReadAhead = mapOf("cache-secs" to "1", "demuxer-readahead-secs" to "1")
