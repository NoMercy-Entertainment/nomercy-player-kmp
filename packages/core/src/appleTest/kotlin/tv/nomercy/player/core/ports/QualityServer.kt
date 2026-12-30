// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.UIntVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import platform.posix.AF_INET
import platform.posix.EAGAIN
import platform.posix.F_SETFL
import platform.posix.O_NONBLOCK
import platform.posix.SOCK_STREAM
import platform.posix.SOL_SOCKET
import platform.posix.SO_NOSIGPIPE
import platform.posix.accept
import platform.posix.bind
import platform.posix.close
import platform.posix.fcntl
import platform.posix.getsockname
import platform.posix.listen
import platform.posix.posix_errno
import platform.posix.recv
import platform.posix.send
import platform.posix.setsockopt
import platform.posix.sockaddr_in
import platform.posix.socket

private const val LOOPBACK = 0x0100007fu
private const val CHUNK = 4_096
private const val RETRY_MS = 2L
private const val REQUEST_TIMEOUT_MS = 30_000L

@OptIn(ExperimentalForeignApi::class)
internal fun withQualityServer(
	line: QualityLine,
	broadcast: BroadcastWindow? = null,
	play: (String) -> Unit,
) {
	val samples = runBlocking { readApplePlaylist("http://127.0.0.1:8787/ladder.txt", emptyMap()) }
	val title = QualityTitle(checkNotNull(samples) { "Start the Gradle simulator host" }.trim().lines())
	val listener = socket(AF_INET, SOCK_STREAM, 0)
	check(listener >= 0)
	try {
		val port = listenOnLoopback(listener)
		runBlocking {
			val server = launch(Dispatchers.Default) { QualityServer(title, QualityThrottle(line), broadcast).serve(listener) }
			try {
				val path = if (broadcast == null) "master.m3u8" else "$LOW/index.m3u8"
				play("http://127.0.0.1:$port/$path")
			} finally {
				server.cancelAndJoin()
			}
		}
	} finally {
		close(listener)
	}
}

@OptIn(ExperimentalForeignApi::class)
private fun listenOnLoopback(listener: Int): Int =
	memScoped {
		val address = alloc<sockaddr_in>()
		val length = alloc<UIntVar>()
		length.value = sizeOf<sockaddr_in>().toUInt()
		address.sin_len = length.value.toUByte()
		address.sin_family = AF_INET.toUByte()
		address.sin_addr.s_addr = LOOPBACK
		address.sin_port = 0u
		check(bind(listener, address.ptr.reinterpret(), length.value) == 0)
		check(listen(listener, 8) == 0)
		check(fcntl(listener, F_SETFL, O_NONBLOCK) == 0)
		check(getsockname(listener, address.ptr.reinterpret(), length.ptr) == 0)
		val port = address.sin_port.toInt()
		(port shr 8) or ((port and 255) shl 8)
	}

@OptIn(ExperimentalForeignApi::class)
private class QualityServer(
	private val title: QualityTitle,
	private val throttle: QualityThrottle,
	private val broadcast: BroadcastWindow?,
) {
	suspend fun serve(listener: Int) =
		coroutineScope {
			while (isActive) {
				val client = accept(listener, null, null)
				if (client >= 0) {
					launch(start = CoroutineStart.UNDISPATCHED) { respond(client) }
				} else {
					check(posix_errno() == EAGAIN)
					delay(RETRY_MS)
				}
			}
		}

	private suspend fun respond(client: Int) {
		try {
			prepare(client)
			withTimeout(REQUEST_TIMEOUT_MS) { transfer(client) }
		} finally {
			close(client)
		}
	}

	private suspend fun transfer(client: Int) {
		val request = readRequest(client) ?: return
		val path = request.substringAfter(' ').substringBefore(' ').substringBefore('?')
		val original = title.serve(path)
		val response = if (broadcast != null && original != null) broadcast.serve(original) else original
		if (!write(client, header(response).encodeToByteArray(), null)) return
		if (response != null && request.startsWith("GET ")) write(client, response.bytes, response.piece)
	}

	// AVPlayer can abandon an expensive piece in the middle of a write.
	private fun prepare(client: Int) =
		memScoped {
			val enabled = alloc<IntVar>()
			enabled.value = 1
			check(setsockopt(client, SOL_SOCKET, SO_NOSIGPIPE, enabled.ptr, sizeOf<IntVar>().toUInt()) == 0)
			check(fcntl(client, F_SETFL, O_NONBLOCK) == 0)
		}

	private fun header(response: QualityResponse?): String {
		val status = if (response == null) "404 Not Found" else "200 OK"
		return "HTTP/1.1 $status\r\nConnection: close\r\nCache-Control: no-store\r\n" +
			"Content-Type: ${response?.contentType ?: "text/plain"}\r\nContent-Length: ${response?.bytes?.size ?: 0}\r\n\r\n"
	}

	private suspend fun readRequest(client: Int): String? {
		val bytes = ByteArray(CHUNK)
		var request = ""
		while (request.length < 16_384) {
			val count = bytes.usePinned { recv(client, it.addressOf(0), bytes.size.toULong(), 0) }.toInt()
			if (count < 0 && posix_errno() == EAGAIN) {
				delay(RETRY_MS)
				continue
			}
			if (count <= 0) return null
			request += bytes.decodeToString(endIndex = count)
			if ("\r\n\r\n" in request) return request
		}
		return null
	}

	private suspend fun write(
		client: Int,
		bytes: ByteArray,
		piece: Int?,
	): Boolean {
		var offset = 0
		while (offset < bytes.size) {
			val length = minOf(CHUNK, bytes.size - offset)
			if (piece != null) throttle.pace(piece, length)
			val sent = bytes.usePinned { send(client, it.addressOf(offset), length.toULong(), 0) }.toInt()
			if (sent < 0 && posix_errno() == EAGAIN) {
				delay(RETRY_MS)
				continue
			}
			if (sent <= 0) return false
			offset += sent
		}
		return true
	}
}
