// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ass

// Shared by the device tests of this module and of ui-compose.
internal object AssDeviceScripts {
	val MOTION: String =
		"""
		[Script Info]
		ScriptType: v4.00+
		PlayResX: 320
		PlayResY: 180
		[V4+ Styles]
		Style: Default,Arial,24
		[Events]
		Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
		Dialogue: 0,0:00:01.00,0:00:01.50,Default,,0,0,0,,{\an7\move(10,30,210,30)\bord0\shad0\1c&H0000FF&\p1}m 0 0 l 24 0 24 24 0 24
		Dialogue: 0,0:00:01.50,0:00:01.75,Default,,0,0,0,,{\an7\pos(260,30)\bord0\shad0\1c&H00FF00&\p1}m 0 0 l 24 0 24 24 0 24
		""".trimIndent()

	// One full-screen color per 50 ms: red from 8.03, blue from 8.08, green from 8.13.
	val BOUNDARIES: String =
		"""
		[Script Info]
		ScriptType: v4.00+
		PlayResX: 320
		PlayResY: 180
		[V4+ Styles]
		Style: Default,Arial,24
		[Events]
		Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
		Dialogue: 0,0:00:08.03,0:00:08.08,Default,,0,0,0,,{\an7\pos(0,0)\bord0\shad0\1c&H0000FF&\p1}m 0 0 l 320 0 320 180 0 180
		Dialogue: 0,0:00:08.08,0:00:08.13,Default,,0,0,0,,{\an7\pos(0,0)\bord0\shad0\1c&HFF0000&\p1}m 0 0 l 320 0 320 180 0 180
		Dialogue: 0,0:00:08.13,0:00:08.18,Default,,0,0,0,,{\an7\pos(0,0)\bord0\shad0\1c&H00FF00&\p1}m 0 0 l 320 0 320 180 0 180
		""".trimIndent()
}
