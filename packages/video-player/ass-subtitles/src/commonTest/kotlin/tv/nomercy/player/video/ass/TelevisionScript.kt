// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ass

import tv.nomercy.player.core.controllers.ComposedPlayer
import tv.nomercy.player.core.ports.FetchResponse
import tv.nomercy.player.video.subtitles.AssRenderer
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val TV_TRACK_SIZE = 118_352_131
private const val TV_EVENTS = 28_833
private const val TV_DRAWINGS = 22_878

// No full-size String in the fixture itself. A non-Latin header forces a
// full-file UTF-16 allocation if the player accidentally decodes everything.
private fun televisionScript(): ByteArray {
	val bytes = ByteArray(TV_TRACK_SIZE).apply { fill(' '.code.toByte()) }
	val header = "[Script Info]\nTitle: 日本語\n[V4+ Styles]\nStyle: Default,TestSans,48\n[Events]\n".encodeToByteArray()
	val drawing = "Dialogue: 0,0:00:01.00,0:00:02.00,Default,,0,0,0,,{\\p1}m 0 0 l 1 1".encodeToByteArray()
	val text = "Dialogue: 0,0:00:01.00,0:00:02.00,Default,,0,0,0,,Text".encodeToByteArray()
	header.copyInto(bytes)
	var at = header.size
	val textBytes = (TV_EVENTS - TV_DRAWINGS) * (text.size + 1)
	repeat(TV_EVENTS) { index ->
		val vector = index < TV_DRAWINGS
		val size = if (vector) (bytes.size - at - textBytes) / (TV_DRAWINGS - index) else text.size + 1
		(if (vector) drawing else text).copyInto(bytes, at)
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
