// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ass

import tv.nomercy.libass.AssRenderer
import tv.nomercy.player.core.controllers.ComposedPlayer
import tv.nomercy.player.core.ports.FetchResponse
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val TV_TRACK_SIZE = 118_352_131
private const val TV_EVENTS = 28_833
private const val TV_DRAWINGS = 22_878

private const val DRAWING_BYTES = 115_700_000
private const val LONGEST_LINE = 60_985
private const val FIRST_MS = 1_000
private const val CUE_MS = 50

private fun timestamp(ms: Int): String {
	val seconds = ms / 1_000

	fun two(n: Int): String = n.toString().padStart(2, '0')
	return "0:" + two(seconds / 60) + ":" + two(seconds % 60) + "." + two(ms % 1_000 / 10)
}

// A solid marker followed by non-overlapping contours. Copy only whole
// contours, even on the longest line. The first square is the pixel oracle.
private fun signPath(): ByteArray =
	buildString {
		append("m 0 0 l 48 0 48 48 0 48 ")
		var index = 0
		while (length <= LONGEST_LINE) {
			val x = 56 + (index % 50) * 4
			val y = (index / 50) * 4
			append("m $x $y l ${x + 2} $y ${x + 2} ${y + 2} $x ${y + 2} ")
			index++
		}
	}.encodeToByteArray()

private fun eventSize(
	index: Int,
	drawingsEnd: Int,
	at: Int,
): Int =
	when {
		index == 0 -> LONGEST_LINE + 1
		index < TV_DRAWINGS -> (drawingsEnd - at) / (TV_DRAWINGS - index)
		else -> (TV_TRACK_SIZE - at) / (TV_EVENTS - index)
	}

// Keep only the original bytes and one line of working memory. Each 50 ms
// cue has its own time slot so the native test can render the loaded track.
private fun televisionScript(): ByteArray {
	val bytes = ByteArray(TV_TRACK_SIZE).apply { fill(' '.code.toByte()) }
	val header =
		(
			"[Script Info]\nTitle: 日本語\nPlayResX: 1920\nPlayResY: 1080\n" +
				"[V4+ Styles]\nStyle: Default,TestSans,48\n[Events]\n" +
				"Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\n"
		).encodeToByteArray()
	header.copyInto(bytes)
	val paths = signPath()
	val text = "Dialogue with a long subtitle line. ".repeat(16).encodeToByteArray()
	var at = header.size
	repeat(TV_EVENTS) { index ->
		val vector = index < TV_DRAWINGS
		val size = eventSize(index, drawingsEnd = header.size + DRAWING_BYTES, at = at)
		val start = FIRST_MS + index * CUE_MS
		val x = if (index % 2 == 0) 100 else 1200
		val tags = if (vector) "{\\an7\\pos($x,100)\\bord0\\shad0\\1a&H00&\\p1}" else ""
		val prefix =
			"Dialogue: 0,${timestamp(start)},${timestamp(start + CUE_MS)},Default,,0,0,0,,$tags".encodeToByteArray()
		prefix.copyInto(bytes, at)
		var count = size - prefix.size - 1
		if (vector) {
			while (paths[count] != 'm'.code.toByte()) count--
		}
		(if (vector) paths else text).copyInto(bytes, at + prefix.size, 0, count)
		at += size
		bytes[at - 1] = '\n'.code.toByte()
	}
	check(at == bytes.size)
	return bytes
}

internal suspend fun withTelevisionTrack(
	renderer: AssRenderer,
	checkLoaded: suspend (AssSubtitlesPlugin, ByteArray) -> Unit,
) {
	val bytes = televisionScript()
	var downloads = 0
	val player =
		ComposedPlayer(
			backend = null,
			fetcher = { _, _ ->
				downloads++
				FetchResponse(200, emptyMap(), bytes)
			},
		)
	val plugin = AssSubtitlesPlugin(renderer)
	player.setup()
	player.addPlugin(plugin)
	try {
		assertTrue(plugin.load("https://media.example.test/subs/eng.full.ass", null))
		checkLoaded(plugin, bytes)
		assertEquals(1, downloads)
	} finally {
		plugin.dispose()
	}
}
