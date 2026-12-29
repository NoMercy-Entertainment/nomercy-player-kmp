// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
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

private const val MEDIA_SEQUENCE = "#EXT-X-MEDIA-SEQUENCE:"
private const val STREAM_TAG = "#EXT-X-STREAM-INF:"

internal fun lastSequence(lines: List<String>): Long? {
	if ("#EXT-X-ENDLIST" !in lines) return null
	val tag = lines.firstOrNull { it.startsWith(MEDIA_SEQUENCE) }
	val first = if (tag == null) 0L else tag.removePrefix(MEDIA_SEQUENCE).toLongOrNull() ?: return null
	val count = lines.count { it.startsWith("#EXTINF:") }
	return (first + count - 1).takeIf { count > 0 }
}

internal fun isMpvPlaylist(address: String): Boolean = PLAYLIST_URL.matches(address)

internal fun URLConnection.playlistLines(): List<String> =
	getInputStream().bufferedReader().use { reader -> reader.readLines().map(String::trim) }

private class PlaylistReading(
	val isOpen: Boolean,
	val pollSeconds: Long,
	val last: Long?,
	val empty: Boolean,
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

	@Volatile var last: Long? = null
		private set

	@Volatile private var turn: Int = 0

	private val worker: ScheduledExecutorService =
		Executors.newSingleThreadScheduledExecutor { runnable ->
			Thread(runnable, "nomercy-mpv-playlist").apply { isDaemon = true }
		}

	// The initial read decides whether to open the file. Only a changing playlist needs the worker.
	suspend fun watch(
		source: MpvAddress,
		options: LoadOptions,
	): Boolean? {
		val mine: Int = stop()
		val url = source.url
		val path = "://" !in url && !url.startsWith("file:")
		val local = path && url.endsWith(".m3u8", ignoreCase = true)
		val address = if (local) File(url).toURI().toString() else url
		val file = address.startsWith("file:") && address.endsWith(".m3u8", ignoreCase = true)
		if (!file && !isMpvPlaylist(address)) return true
		val reading = withContext(Dispatchers.IO) { look(address, options, mine, source.lines) }
		return (reading?.empty != true).takeIf { mine == turn }
	}

	@Synchronized
	fun stop(): Int {
		turn += 1
		last = null
		publish(false)
		return turn
	}

	fun close() {
		stop()
		worker.shutdownNow()
	}

	private fun look(
		url: String,
		options: LoadOptions,
		mine: Int,
		initial: List<String>? = null,
	): PlaylistReading? {
		if (mine != turn) return null

		// An unreadable playlist says nothing, so the last answer stands and it is asked again.
		val reading: PlaylistReading? =
			try {
				read(URI(url), options, initial)
			} catch (_: IOException) {
				null
			} catch (_: IllegalArgumentException) {
				return null
			}
		val isAsked: Boolean = settle(reading, mine)
		val wait: Long = reading?.pollSeconds ?: DEFAULT_POLL_SECONDS
		if (isAsked) worker.schedule(Runnable { look(url, options, mine) }, wait, TimeUnit.SECONDS)
		return reading
	}

	// True when the playlist can still change and nothing replaced it.
	@Synchronized
	private fun settle(
		reading: PlaylistReading?,
		mine: Int,
	): Boolean {
		if (mine != turn) return false
		if (reading != null) {
			last = reading.last
			publish(reading.isOpen)
		}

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
		options: LoadOptions,
		initial: List<String>?,
	): PlaylistReading {
		val lines: List<String> = initial ?: lines(address, options)
		val variantTag: Int = lines.indexOfFirst { it.startsWith(STREAM_TAG) }
		if (variantTag < 0) return readingOf(lines)

		val variant: String =
			lines.drop(variantTag + 1).firstOrNull { it.isNotEmpty() && !it.startsWith("#") }
				?: return readingOf(lines)

		val child = address.resolve(variant)
		if (child.scheme != address.scheme && child.scheme != "https") return readingOf(lines)
		val onlyVariant = lines.count { it.startsWith(STREAM_TAG) } == 1
		return readingOf(lines(child, options), onlyVariant)
	}

	private fun readingOf(
		lines: List<String>,
		onlyVariant: Boolean = true,
	): PlaylistReading {
		val target: Long? =
			lines.firstOrNull { it.startsWith(TARGET_DURATION) }?.removePrefix(TARGET_DURATION)?.toLongOrNull()

		val text = lines.joinToString("\n")
		return PlaylistReading(
			isOpen = isGrowingPlaylist(text),
			pollSeconds = target?.coerceAtLeast(1L) ?: DEFAULT_POLL_SECONDS,
			last = lastSequence(lines),
			empty = onlyVariant && isEmptyPlaylist(text),
		)
	}

	private fun lines(
		address: URI,
		options: LoadOptions,
	): List<String> {
		val connection: URLConnection = address.toURL().openConnection()
		connection.connectTimeout = TIMEOUT_MILLIS
		connection.readTimeout = TIMEOUT_MILLIS
		val allowed = options.headersAt(address.toString())
		for ((name, value) in allowed) connection.setRequestProperty(name, value)

		return connection.playlistLines()
	}
}
