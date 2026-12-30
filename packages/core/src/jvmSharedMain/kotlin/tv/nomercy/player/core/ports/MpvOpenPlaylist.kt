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
import java.net.HttpURLConnection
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

private fun isLocalPath(address: String): Boolean = "://" !in address && !address.startsWith("file:")

internal fun isMpvPlaylist(address: String): Boolean =
	if (isLocalPath(address) || address.startsWith("file:")) {
		address.endsWith(".m3u8", ignoreCase = true)
	} else {
		PLAYLIST_URL.matches(address)
	}

internal fun URLConnection.playlistLines(): List<String> =
	getInputStream().bufferedReader().use { reader -> reader.readLines().map(String::trim) }

private class PlaylistReading(
	val isOpen: Boolean,
	val hasProgramTime: Boolean,
	val pollSeconds: Long,
	val last: Long?,
	val empty: Boolean,
	val awaitingFirstPiece: Boolean,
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

	@Volatile var hasProgramTime: Boolean = false
		private set

	@Volatile private var turn: Int = 0
	private var pending: HttpURLConnection? = null

	private val worker: ScheduledExecutorService =
		Executors.newSingleThreadScheduledExecutor { runnable ->
			Thread(runnable, "nomercy-mpv-playlist").apply { isDaemon = true }
		}

	// Only a playlist that can rule out every rendition must finish before loadfile.
	suspend fun watch(
		source: MpvAddress,
		options: LoadOptions,
	): Boolean? {
		val mine: Int = stop()
		val url = source.url
		if (!isMpvPlaylist(url)) return true
		val address = if (isLocalPath(url)) File(url).toURI().toString() else url
		val reading = withContext(Dispatchers.IO) { look(address, options, mine, source.lines, beforeOpen = true) }
		return (reading?.empty != true).takeIf { mine == turn }
	}

	@Synchronized
	fun stop(): Int {
		turn += 1
		pending?.disconnect()
		pending = null
		last = null
		hasProgramTime = false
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
		beforeOpen: Boolean = false,
	): PlaylistReading? {
		if (mine != turn) return null

		return try {
			val address = URI(url)
			val playlist = initial ?: lines(address, options, mine)
			// One empty variant cannot rule out the others. Check its live edge alongside playback.
			if (beforeOpen && playlist.count { it.startsWith(STREAM_TAG) } > 1) {
				checkVariants(url, options, mine, playlist)
				null
			} else {
				scheduleNext(url, options, mine, read(address, options, playlist, mine))
			}
		} catch (_: IOException) {
			scheduleNext(url, options, mine, null)
		} catch (_: IllegalArgumentException) {
			null
		}
	}

	@Synchronized
	private fun checkVariants(
		url: String,
		options: LoadOptions,
		mine: Int,
		playlist: List<String>,
	) {
		if (mine == turn) worker.execute { look(url, options, mine, playlist) }
	}

	@Synchronized
	private fun scheduleNext(
		url: String,
		options: LoadOptions,
		mine: Int,
		reading: PlaylistReading?,
	): PlaylistReading? {
		val isAsked: Boolean = settle(reading, mine)
		val wait: Long = reading?.pollSeconds ?: DEFAULT_POLL_SECONDS
		if (isAsked) worker.schedule(Runnable { look(url, options, mine) }, wait, TimeUnit.SECONDS)
		return reading
	}

	// True when the playlist can still change and nothing replaced it.
	private fun settle(
		reading: PlaylistReading?,
		mine: Int,
	): Boolean {
		if (mine != turn) return false
		if (reading != null) {
			last = reading.last
			hasProgramTime = reading.hasProgramTime
			publish(reading.isOpen)
		}

		return reading?.isOpen != false || reading.awaitingFirstPiece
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
		lines: List<String>,
		mine: Int,
	): PlaylistReading {
		val variant = firstVariant(lines) ?: return readingOf(lines)

		val child = address.resolve(variant)
		if (child.scheme != address.scheme && child.scheme != "https") return readingOf(lines)
		val onlyVariant = lines.count { it.startsWith(STREAM_TAG) } == 1
		return readingOf(lines(child, options, mine), onlyVariant)
	}

	private fun firstVariant(lines: List<String>): String? {
		val tag = lines.indexOfFirst { it.startsWith(STREAM_TAG) }
		if (tag < 0) return null
		return lines.drop(tag + 1).firstOrNull { it.isNotEmpty() && !it.startsWith("#") }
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
			hasProgramTime = lines.any { it.startsWith("#EXT-X-PROGRAM-DATE-TIME:") },
			pollSeconds = target?.coerceAtLeast(1L) ?: DEFAULT_POLL_SECONDS,
			last = lastSequence(lines),
			empty = onlyVariant && isEmptyPlaylist(text),
			awaitingFirstPiece = target != null && "#EXT-X-ENDLIST" !in lines,
		)
	}

	private fun lines(
		address: URI,
		options: LoadOptions,
		mine: Int,
	): List<String> {
		val connection: URLConnection = address.toURL().openConnection()
		connection.connectTimeout = TIMEOUT_MILLIS
		connection.readTimeout = TIMEOUT_MILLIS
		val allowed = options.headersAt(address.toString())
		for ((name, value) in allowed) connection.setRequestProperty(name, value)

		if (connection !is HttpURLConnection) return connection.playlistLines()
		synchronized(this) {
			if (turn != mine) throw IOException("Playlist replaced")
			pending = connection
		}
		return try {
			connection.playlistLines()
		} finally {
			synchronized(this) {
				if (pending === connection) pending = null
			}
			connection.disconnect()
		}
	}
}
