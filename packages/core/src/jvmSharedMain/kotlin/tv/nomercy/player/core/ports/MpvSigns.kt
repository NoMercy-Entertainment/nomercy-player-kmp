// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import tv.nomercy.player.core.device.Part
import tv.nomercy.player.core.net.HttpStatus
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

// A file that is cut off logs one or two decode errors; a damaged one logs tens (measured 46 and 76).
private const val DAMAGE_LINES = 8

private const val READ_TIMEOUT_MS = 3_000
private val SKIPPED_SEGMENT = Regex("hls: Segment ([0-9]+) of playlist ([0-9]+) .*skipping")

/** What the log of mpv shows that no event of mpv says. */
internal sealed interface MpvSign {
	data class Damaged(
		val part: Part,
	) : MpvSign

	data class PieceLost(
		val sequence: Long?,
		val playlist: Int?,
		val inARow: Int = 1,
		val cause: MpvLogCause? = null,
	) : MpvSign {
		// The playlist reader follows only the first variant.
		fun isLast(last: Long?): Boolean = playlist == 0 && last != null && sequence == last
	}
}

// The log is read on the event pump's thread, the rest on the poll's and the caller's.
internal class MpvSigns {
	@Volatile var isLineAway: Boolean = false
		private set

	@Volatile var isPlaylistEmpty: Boolean = false
		private set

	private var pictureLines = 0
	private var soundLines = 0
	private var toldDamage = false
	private val losses = mutableMapOf<Int, MpvSign.PieceLost>()
	private var requestFailure: MpvLogCause? = null

	@Synchronized
	fun restart() {
		isLineAway = false
		isPlaylistEmpty = false
		pictureLines = 0
		soundLines = 0
		toldDamage = false
		losses.clear()
		requestFailure = null
	}

	fun dataCameBack() {
		isLineAway = false
	}

	@Synchronized
	fun take(
		prefix: String,
		text: String,
	): MpvSign? {
		val line: String = text.trim()
		if (isPictureError(prefix, line)) return damageAt(++pictureLines, Part.VIDEO_DECODER)
		if (prefix == "ad" && line.startsWith("Error decoding audio")) {
			return damageAt(++soundLines, Part.SOUND_DECODER)
		}
		val cause: MpvLogCause? = causeOfMpvLog(prefix, line)
		if (cause != null) {
			requestFailure = cause
			isLineAway = cause.httpStatus == null || cause.httpStatus == HttpStatus.SERVICE_UNAVAILABLE
		}
		return if (prefix == "ffmpeg/demuxer") fromPlaylist(line) else null
	}

	private fun isPictureError(
		prefix: String,
		line: String,
	): Boolean =
		(prefix == "ffmpeg" && line.startsWith("NULL: ")) ||
			(prefix == "vd" && line.startsWith("Error while decoding frame"))

	private fun damageAt(
		count: Int,
		part: Part,
	): MpvSign? {
		if (count < DAMAGE_LINES || toldDamage) return null
		toldDamage = true
		return MpvSign.Damaged(part)
	}

	private fun fromPlaylist(line: String): MpvSign? {
		if (line.startsWith("hls: Empty segment")) isPlaylistEmpty = true
		val isSkipped: Boolean = line.startsWith("hls: Segment") && line.endsWith("skipping")
		if (!isSkipped) return null
		val fields = SKIPPED_SEGMENT.matchEntire(line)?.groupValues
		val sequence = fields?.get(1)?.toLongOrNull()
		val playlist = fields?.get(2)?.toIntOrNull()
		val cause = requestFailure
		requestFailure = null
		if (sequence == null || playlist == null) return MpvSign.PieceLost(sequence, playlist)
		val previous = losses[playlist]
		val count =
			when (previous?.sequence) {
				sequence -> previous.inARow
				sequence - 1 -> previous.inARow + 1
				else -> 1
			}
		return MpvSign.PieceLost(sequence, playlist, count, cause).also { losses[playlist] = it }
	}
}

/** Bytes of the file mpv plays, asked with the headers of playback. Null when they cannot be read. */
internal fun readSourceBytes(
	url: String,
	headers: Map<String, String>,
	from: Long,
	length: Int,
): ByteArray? =
	try {
		if (url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)) {
			readOverHttp(URL(url), headers, from, length)
		} else {
			readFromDisk(url, from, length)
		}
	} catch (_: IOException) {
		null
	} catch (_: IllegalArgumentException) {
		null
	}

private fun readOverHttp(
	address: URL,
	headers: Map<String, String>,
	from: Long,
	length: Int,
): ByteArray? {
	val connection = address.openConnection() as HttpURLConnection
	return try {
		connection.ask(headers, from, length)
		// A server that ignores the range sends the file from its start, so only that start is usable.
		if (connection.sends(from)) connection.body(length) else null
	} finally {
		connection.disconnect()
	}
}

private fun HttpURLConnection.ask(
	headers: Map<String, String>,
	from: Long,
	length: Int,
) {
	connectTimeout = READ_TIMEOUT_MS
	readTimeout = READ_TIMEOUT_MS
	headers.forEach(::setRequestProperty)
	setRequestProperty("Range", "bytes=$from-${from + length - 1}")
}

private fun HttpURLConnection.body(length: Int): ByteArray = inputStream.use { it.readNBytesCompat(length) }

private fun HttpURLConnection.sends(from: Long): Boolean =
	responseCode == HttpURLConnection.HTTP_PARTIAL || (from == 0L && responseCode == HttpURLConnection.HTTP_OK)

private fun readFromDisk(
	url: String,
	from: Long,
	length: Int,
): ByteArray? {
	val path: String = if (url.startsWith("file:")) URI(url).path else url
	return RandomAccessFile(path, "r").use { file ->
		val left: Long = file.length() - from
		if (left <= 0L) return null
		file.seek(from)
		ByteArray(minOf(left, length.toLong()).toInt()).also(file::readFully)
	}
}

// InputStream.readNBytes is not on every Android this library runs on.
private fun java.io.InputStream.readNBytesCompat(length: Int): ByteArray {
	val bytes = ByteArray(length)
	var filled = 0
	while (filled < length) {
		val count: Int = read(bytes, filled, length - filled)
		if (count < 0) break
		filled += count
	}
	return bytes.copyOf(filled)
}
