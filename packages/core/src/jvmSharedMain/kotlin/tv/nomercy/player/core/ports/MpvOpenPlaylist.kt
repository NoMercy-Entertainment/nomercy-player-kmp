// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import java.io.IOException
import java.net.URI
import java.net.URLConnection
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

private const val DEFAULT_POLL_SECONDS = 2L

internal fun isUnbounded(duration: String?): Boolean =
	when (duration?.lowercase()) {
		"inf", "+inf", "infinity", "+infinity" -> true
		else -> false
	}

private const val TIMEOUT_MILLIS = 5_000
private const val TARGET_DURATION = "#EXT-X-TARGETDURATION:"
private val PLAYLIST_URL = Regex("^https?://[^?#]*\\.m3u8([?#].*)?$", RegexOption.IGNORE_CASE)

private class PlaylistReading(
	val isOpen: Boolean,
	val pollSeconds: Long,
)

private const val CACHE_SECONDS = "cache-secs"

// libmpv has no catch-up of its own; only the forward buffer is followed here.
internal class MpvLiveBuffer(
	private val read: (String) -> String?,
	private val write: (String, String) -> Unit,
) {
	@Volatile var options: LiveSyncOptions = LiveSyncOptions()

	// What libmpv buffers for a film, kept while a live stream has its own.
	private var filmSeconds: String? = null

	fun follow(isOpen: Boolean) {
		if (isOpen) {
			filmSeconds = filmSeconds ?: read(CACHE_SECONDS)
			write(CACHE_SECONDS, options.forwardBuffer.toString())
		} else {
			filmSeconds?.let { write(CACHE_SECONDS, it) }
		}
	}
}

/**
 * Whether the HLS playlist of a source is still open.
 *
 * libmpv reads the same for an open playlist and an ended one, so the playlist itself is asked.
 */
internal class MpvOpenPlaylist(
	private val onChange: () -> Unit,
) {
	@Volatile var isOpen: Boolean = false
		private set

	@Volatile private var turn: Int = 0

	private val worker: ScheduledExecutorService =
		Executors.newSingleThreadScheduledExecutor { runnable ->
			Thread(runnable, "nomercy-mpv-playlist").apply { isDaemon = true }
		}

	// Set by [watch]: a variant on another host must not get what the master got.
	@Volatile
	private var gate: HeaderGate? = null

	fun watch(
		url: String,
		headers: Map<String, String>,
		limit: HeaderGate? = null,
	) {
		val mine: Int = stop()
		gate = limit
		if (PLAYLIST_URL.matches(url)) worker.execute { look(url, headers, mine) }
	}

	@Synchronized
	fun stop(): Int {
		turn += 1
		publish(false)
		return turn
	}

	fun close() {
		stop()
		worker.shutdownNow()
	}

	private fun look(
		url: String,
		headers: Map<String, String>,
		mine: Int,
	) {
		if (mine != turn) return

		// An unreadable playlist says nothing, so the last answer stands and it is asked again.
		val reading: PlaylistReading? =
			try {
				read(URI(url), headers)
			} catch (_: IOException) {
				null
			}
		val isAsked: Boolean = settle(reading, mine)
		val wait: Long = reading?.pollSeconds ?: DEFAULT_POLL_SECONDS
		if (isAsked) worker.schedule({ look(url, headers, mine) }, wait, TimeUnit.SECONDS)
	}

	// True when the playlist can still change and nothing replaced it.
	@Synchronized
	private fun settle(
		reading: PlaylistReading?,
		mine: Int,
	): Boolean {
		if (mine != turn) return false
		if (reading != null) publish(reading.isOpen)

		return reading?.isOpen != false
	}

	private fun publish(open: Boolean) {
		if (open == isOpen) return

		isOpen = open
		onChange()
	}

	// A master playlist never ends by itself; its first variant says whether the stream did.
	private fun read(
		address: URI,
		headers: Map<String, String>,
	): PlaylistReading {
		val lines: List<String> = lines(address, headers)
		val variantTag: Int = lines.indexOfFirst { it.startsWith("#EXT-X-STREAM-INF") }
		if (variantTag < 0) return readingOf(lines)

		val variant: String =
			lines.drop(variantTag + 1).firstOrNull { it.isNotEmpty() && !it.startsWith("#") }
				?: return readingOf(lines)

		return readingOf(lines(address.resolve(variant), headers))
	}

	private fun readingOf(lines: List<String>): PlaylistReading {
		val target: Long? =
			lines.firstOrNull { it.startsWith(TARGET_DURATION) }?.removePrefix(TARGET_DURATION)?.toLongOrNull()

		return PlaylistReading(
			isOpen = lines.any { it.startsWith("#EXTINF") } && "#EXT-X-ENDLIST" !in lines,
			pollSeconds = target?.coerceAtLeast(1L) ?: DEFAULT_POLL_SECONDS,
		)
	}

	private fun lines(
		address: URI,
		headers: Map<String, String>,
	): List<String> {
		val connection: URLConnection = address.toURL().openConnection()
		connection.connectTimeout = TIMEOUT_MILLIS
		connection.readTimeout = TIMEOUT_MILLIS
		val allowed: Map<String, String> = gate?.headersFor(address.toString(), headers) ?: headers
		for ((name, value) in allowed) connection.setRequestProperty(name, value)

		return connection.getInputStream().bufferedReader().use { reader -> reader.readLines().map(String::trim) }
	}
}
