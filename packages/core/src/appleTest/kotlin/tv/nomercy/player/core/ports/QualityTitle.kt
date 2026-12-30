// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.io.encoding.Base64

internal const val PIECE_MS = 3_200
internal const val PIECES = 30
internal const val LOW = 360
internal const val MIDDLE = 540
internal const val HIGH = 720
internal const val LOW_RATE = 580_000
private const val BITS_PER_BYTE = 8
private const val MILLIS_PER_SECOND = 1_000
private const val PLAYLIST = "application/vnd.apple.mpegurl"

internal data class QualityResponse(
	val contentType: String,
	val bytes: ByteArray,
	val piece: Int? = null,
)

// Each sample is one black 3.2 s GOP from ffmpeg (libx264, 10 fps, no B frames,
// timescale 1000, empty_moov+default_base_moof+frag_keyframe+skip_trailer).
// Reuse the pictures. Every fragment needs its own sequence and decode time.
private class Variant(
	val height: Int,
	val rate: Int,
	sample: String,
) {
	private val bytes = Base64.decode(sample)
	private val movie = bytes.box("moof")
	private val sequence = bytes.box("mfhd") - movie + 12
	private val timestamp = bytes.box("tfdt") - movie + 16
	private val size = (rate.toLong() * PIECE_MS / MILLIS_PER_SECOND / BITS_PER_BYTE).toInt()

	val entry =
		"#EXT-X-STREAM-INF:BANDWIDTH=$rate,RESOLUTION=${height * 16 / 9}x$height," +
			"CODECS=\"avc1.64001f\"\n$height/index.m3u8"

	fun serve(name: String): QualityResponse? =
		when (name) {
			"index.m3u8" -> QualityResponse(PLAYLIST, playlist)
			"init.mp4" -> QualityResponse("video/mp4", bytes.copyOf(movie))
			else ->
				name
					.removeSuffix(".m4s")
					.toIntOrNull()
					?.takeIf { it in 0 until PIECES }
					?.let(::fragment)
		}

	private fun fragment(index: Int): QualityResponse {
		val result = ByteArray(size)
		val padding = size - (bytes.size - movie)
		// An ISO free box costs real transfer time without storing megabytes of filler.
		result.putInt(0, padding)
		"free".encodeToByteArray().copyInto(result, 4)
		bytes.copyInto(result, padding, movie)
		result.putInt(padding + sequence, index + 1)
		result.putInt(padding + timestamp, index * PIECE_MS)
		return QualityResponse("video/mp4", result, index)
	}
}

private val playlist = mediaPlaylist()

private fun mediaPlaylist(
	pieces: IntRange = 0 until PIECES,
	live: Boolean = false,
	includeMap: Boolean = true,
): ByteArray =
	buildString {
		appendLine("#EXTM3U")
		appendLine("#EXT-X-VERSION:7")
		appendLine("#EXT-X-TARGETDURATION:4")
		appendLine(if (live) "#EXT-X-MEDIA-SEQUENCE:${pieces.first}" else "#EXT-X-PLAYLIST-TYPE:VOD")
		if (includeMap) appendLine("#EXT-X-MAP:URI=\"init.mp4\"")
		for (index in pieces) {
			appendLine("#EXTINF:${PIECE_MS / MILLIS_PER_SECOND.toDouble()},")
			appendLine("$index.m4s")
		}
		if (!live) appendLine("#EXT-X-ENDLIST")
	}.encodeToByteArray()

internal class BroadcastWindow {
	private val pieces = MutableStateFlow(INITIAL)
	private val fetched = MutableStateFlow(false)

	fun replace() {
		pieces.value = REPLACEMENT
	}

	fun extendWithoutMap() {
		pieces.value = EXTENDED
	}

	fun fetchedNewMedia(): Boolean = fetched.value

	fun serve(response: QualityResponse): QualityResponse? {
		val current = pieces.value
		if (response.contentType == PLAYLIST) {
			return QualityResponse(PLAYLIST, mediaPlaylist(current, live = true, includeMap = current != EXTENDED))
		}
		val index = response.piece ?: return response
		if (index in current && index > INITIAL.last) fetched.value = true
		return response.takeIf { index in current }
	}

	private companion object {
		val INITIAL = 0..7
		val EXTENDED = 0..11
		val REPLACEMENT = 12..19
	}
}

private fun ByteArray.box(name: String): Int {
	val offset =
		(4..size - name.length).first { start ->
			name.indices.all { index -> this[start + index].toInt() == name[index].code }
		}
	return offset - 4
}

private fun ByteArray.putInt(
	offset: Int,
	value: Int,
) {
	repeat(Int.SIZE_BYTES) { index ->
		this[offset + index] = (value ushr ((Int.SIZE_BYTES - index - 1) * BITS_PER_BYTE)).toByte()
	}
}

internal class QualityTitle(
	samples: List<String>,
) {
	private val variants =
		listOf(
			Variant(MIDDLE, 1_200_000, samples[1]),
			Variant(LOW, LOW_RATE, samples[0]),
			Variant(HIGH, 2_390_000, samples[2]),
		)
	private val master =
		variants.joinToString("\n", prefix = "#EXTM3U\n#EXT-X-INDEPENDENT-SEGMENTS\n", postfix = "\n") { it.entry }

	fun serve(path: String): QualityResponse? {
		if (path == "/master.m3u8") return QualityResponse(PLAYLIST, master.encodeToByteArray())
		val height = path.removePrefix("/").substringBefore('/').toIntOrNull()
		return variants.find { it.height == height }?.serve(path.substringAfterLast('/'))
	}
}
