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
import tv.nomercy.player.core.device.reasonOfStatus
import tv.nomercy.player.core.events.StreamFragmentLoadedPayload
import tv.nomercy.player.core.stream.MasterPlaylistRewriter
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.URI
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

private const val TIMEOUT_MS = 10_000
private const val PARALLEL_READS = 4
private const val MAP = "#EXT-X-MAP:"
private const val PART = "#EXTINF:"
private const val UNAVAILABLE = 503
private val RETRYABLE = 500..599

// mpv exposes neither completed fragment transfers nor a hook for rewriting a live playlist.
// Only URLs listed by this load are served, under a private loopback path.
internal class DesktopHlsStream(
	private val source: MpvAddress,
	private val options: LoadOptions,
) {
	private val origin = URI(source.url)
	private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
	private val prefix = "/${UUID.randomUUID()}/"
	private val manifest = prefix + origin.rawPath.substringAfterLast('/')
	private val workers =
		Executors.newFixedThreadPool(PARALLEL_READS) { task ->
			Thread(task, "nomercy-hls").apply { isDaemon = true }
		}

	@Volatile private var resources = emptyMap<String, Piece>()

	@Volatile private var previous = emptyMap<String, Piece>()
	private val active = ConcurrentHashMap.newKeySet<HttpURLConnection>()
	private val input = MpvInput(source, "http://127.0.0.1:${server.address.port}$manifest", ::close)

	@Volatile private var closed = false
	private var first = true

	fun open(): MpvInput {
		server.createContext(prefix) { exchange -> exchange.use(::respond) }
		server.executor = workers
		server.start()
		return input
	}

	private fun close() {
		closed = true
		server.stop(0)
		workers.shutdownNow()
		active.forEach(HttpURLConnection::disconnect)
		input.fragments.clear()
	}

	private fun respond(exchange: HttpExchange) {
		val path = exchange.requestURI.rawPath
		val piece = resources[path] ?: previous[path]
		try {
			when {
				path == manifest -> sendManifest(exchange)
				piece != null -> transfer(exchange, piece)
				else -> exchange.sendResponseHeaders(HttpURLConnection.HTTP_NOT_FOUND, -1)
			}
		} catch (_: IOException) {
			if (!closed && exchange.responseCode < 0) exchange.sendResponseHeaders(UNAVAILABLE, -1)
		} catch (_: IllegalArgumentException) {
			if (exchange.responseCode < 0) exchange.sendResponseHeaders(HttpURLConnection.HTTP_BAD_REQUEST, -1)
		}
	}

	private fun sendManifest(exchange: HttpExchange) {
		val lines = playlist()
		val rewritten = HlsAbsoluteUris.rewrite(withPendingParts(lines).joinToString("\n"), source.url)
		val bytes = route(rewritten.lines()).toByteArray()
		exchange.responseHeaders.set("Content-Type", "application/vnd.apple.mpegurl")
		exchange.sendResponseHeaders(HttpURLConnection.HTTP_OK, bytes.size.toLong())
		exchange.responseBody.write(bytes)
	}

	@Synchronized
	private fun playlist(): List<String> {
		if (first) {
			first = false
			return requireNotNull(source.lines)
		}
		return request(origin) { playlistLines(it.playlistLines(), origin) }
	}

	private fun route(lines: List<String>): String {
		val pieces = mutableMapOf<String, Piece>()
		var segment = false
		val text =
			lines.joinToString("\n", postfix = "\n") { line ->
				when {
					line.startsWith(PART) -> line.also { segment = true }
					line.startsWith(MAP) -> pieces.routeMap(line)
					segment && line.isNotEmpty() && !line.startsWith('#') -> {
						segment = false
						pieces.register(line, initialization = false)
					}
					else -> line
				}
			}
		previous = resources
		resources = pieces
		return text
	}

	private fun MutableMap<String, Piece>.routeMap(line: String): String {
		val url = MasterPlaylistRewriter.attributesOf(line)["URI"] ?: return line
		return line.replace(url, register(url, initialization = true))
	}

	private fun MutableMap<String, Piece>.register(
		url: String,
		initialization: Boolean,
	): String {
		val address = URI.create(url)
		if (address.scheme !in setOf("https", "http")) return url
		val piece = Piece(address, initialization)
		val suffix = address.rawPath.substringAfterLast('/').substringAfterLast('.', "m4s")
		val id = UUID.nameUUIDFromBytes(url.toByteArray())
		val path = "$prefix$id.$suffix"
		this[path] = piece
		return path
	}

	private fun transfer(
		exchange: HttpExchange,
		piece: Piece,
	) {
		val started = System.nanoTime()
		val range = exchange.requestHeaders.getFirst("Range")
		request(piece.address, range) { connection ->
			val status = connection.responseCode
			if (status >= HttpURLConnection.HTTP_BAD_REQUEST) {
				if (piece.initialization) input.missingMap = MpvLogCause(reasonOfStatus(status), status, "HTTP $status")
				exchange.sendResponseHeaders(status, -1)
			} else {
				sendBytes(exchange, connection)
				if (!piece.initialization && !closed) {
					val elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)
					input.fragments.add(StreamFragmentLoadedPayload(piece.address.toString(), elapsed.toDouble()))
				}
			}
		}
	}

	private fun sendBytes(
		exchange: HttpExchange,
		connection: HttpURLConnection,
	) {
		for (header in listOf("Content-Type", "Content-Range", "Accept-Ranges")) {
			connection.getHeaderField(header)?.let { exchange.responseHeaders.set(header, it) }
		}
		val length = connection.contentLengthLong
		exchange.sendResponseHeaders(connection.responseCode, length.coerceAtLeast(0))
		val sent = connection.inputStream.use { it.copyTo(exchange.responseBody) }
		if (length >= 0 && sent != length) throw IOException("Incomplete HLS segment")
	}

	private fun <Result> request(
		address: URI,
		range: String? = null,
		read: (HttpURLConnection) -> Result,
	): Result {
		if (closed) throw IOException("Closed HLS stream")
		val first = connection(address, range)
		using(first) {
			if (it.responseCode !in RETRYABLE) return read(it)
		}
		if (closed) throw IOException("Closed HLS stream")
		return using(connection(address, range), read)
	}

	private inline fun <Result> using(
		connection: HttpURLConnection,
		read: (HttpURLConnection) -> Result,
	): Result {
		active.add(connection)
		try {
			return read(connection)
		} finally {
			active.remove(connection)
			connection.disconnect()
		}
	}

	private fun connection(
		address: URI,
		range: String?,
	): HttpURLConnection {
		val connection = address.toURL().openConnection()
		if (connection !is HttpURLConnection) throw IOException("Invalid HLS URL")
		connection.connectTimeout = TIMEOUT_MS
		connection.readTimeout = TIMEOUT_MS
		options.headersAt(address.toString()).forEach(connection::setRequestProperty)
		if (range != null) connection.setRequestProperty("Range", range)
		return connection
	}

	private data class Piece(
		val address: URI,
		val initialization: Boolean,
	)
}
