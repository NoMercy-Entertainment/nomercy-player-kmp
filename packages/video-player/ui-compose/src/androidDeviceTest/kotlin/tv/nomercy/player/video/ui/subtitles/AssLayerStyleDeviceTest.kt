// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.subtitles

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Rule
import org.junit.Test
import tv.nomercy.player.core.events.SubtitleStyle

private const val SCRIPT_WIDTH_PX = 320
private const val SCRIPT_HEIGHT_PX = 180
private const val LARGE_VTT_PERCENT = 150
private const val SMALL_VTT_PERCENT = 75
private const val STYLE_INK_ROWS = 26
private const val LARGE_INLINE_INK_ROWS = 39
private const val SMALL_INLINE_INK_ROWS = 13
private const val INK_THRESHOLD = 0.5f

private val FALLBACK_SCRIPT =
	"""
	[Script Info]
	ScriptType: v4.00+
	PlayResX: 320
	PlayResY: 180
	[V4+ Styles]
	Format: Name, Fontname, Fontsize, PrimaryColour, Outline, Shadow
	Style: Default,Missing Test Face,48,&H00FFFFFF,0,0
	[Events]
	Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
	Dialogue: 0,0:00:00.00,0:00:02.00,Default,,0,0,0,,HHH
	Dialogue: 0,0:00:02.00,0:00:03.00,Default,,0,0,0,,{\fs72}HHH
	Dialogue: 0,0:00:03.00,0:00:04.00,Default,,0,0,0,,HHH
	Dialogue: 0,0:00:04.00,0:00:05.00,Default,,0,0,0,,{\fs24}HHH
	""".trimIndent()

class AssLayerStyleDeviceTest {
	@get:Rule
	val compose = createComposeRule()

	private val frames = DecoderFrames()
	private val style = mutableStateOf(SubtitleStyle(fontSize = LARGE_VTT_PERCENT))
	private val visible = mutableStateOf(true)

	@Test
	fun aFallbackUsesTheAssStyleAndInlineOverridesRegardlessOfVttSettings() {
		val renderer = deviceRenderer()
		try {
			renderer.loadTrack(FALLBACK_SCRIPT)
			compose.setContent {
				if (visible.value) {
					val size =
						with(LocalDensity.current) {
							Modifier.requiredSize(SCRIPT_WIDTH_PX.toDp(), SCRIPT_HEIGHT_PX.toDp())
						}
					Box(size.background(Color.Black).testTag(SCREEN_TAG)) {
						AssSubtitleLayer(
							renderer,
							{ 0L },
							Modifier.fillMaxSize(),
							subtitleStyle = style.value,
							frames = frames,
						)
					}
				}
			}
			// The font is unavailable. At the authored 320x180 resolution, the 48-unit
			// style must have exactly the same ink at 150% and 75% VTT.
			showAt(seconds = 1.0, inkRows = STYLE_INK_ROWS)
			compose.runOnIdle { style.value = SubtitleStyle(fontSize = SMALL_VTT_PERCENT) }
			showAt(seconds = 2.0, inkRows = LARGE_INLINE_INK_ROWS)
			showAt(seconds = 3.0, inkRows = STYLE_INK_ROWS)
			compose.runOnIdle { style.value = SubtitleStyle() }
			showAt(seconds = 4.0, inkRows = SMALL_INLINE_INK_ROWS)
		} finally {
			frames.retire()
			compose.runOnIdle { visible.value = false }
			compose.waitForIdle()
			renderer.release()
		}
	}

	// Count half-covered rows to ignore the faint antialiasing at glyph edges.
	private fun showAt(
		seconds: Double,
		inkRows: Int,
	) {
		frames.announce(seconds, 0)
		compose.waitUntil(PIXEL_TIMEOUT_MS) {
			val pixels = compose.screenPixels()
			(0 until pixels.height).count { y ->
				(0 until pixels.width).any { x -> pixels[x, y].red >= INK_THRESHOLD }
			} == inkRows
		}
	}
}
