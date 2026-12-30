// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.thumbnails

import androidx.compose.ui.graphics.toPixelMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import org.jetbrains.skia.Color
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface
import tv.nomercy.player.core.cues.SpriteCue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import androidx.compose.ui.graphics.Color as ComposeColor

class TimelinePreviewsJvmTest {
	// line-start/seek-sprite-decoded-small
	@Test
	fun theLastTileKeepsItsOriginalPixelsBeyondFullHd() {
		val surface = Surface.makeRasterN32Premul(2240, 1260)
		val tile = SpriteCue(0.0, 10.0, "sheet.png", x = 1920, y = 1080, width = 320, height = 180)
		val paint = Paint().apply { color = Color.makeRGB(0, 0, 255) }
		surface.canvas.drawRect(Rect.makeXYWH(1920f, 1080f, 320f, 180f), paint)
		val snapshot = surface.makeImageSnapshot()
		val bytes = assertNotNull(snapshot.encodeToData(EncodedImageFormat.PNG)).bytes
		snapshot.close()
		paint.close()
		surface.close()
		val scope = CoroutineScope(Dispatchers.Unconfined)
		try {
			val source = assertNotNull(spriteTileSource(bytes, listOf(tile), scope))
			try {
				val frame = assertNotNull(source.frame(0))
				assertEquals(320, frame.width)
				assertEquals(180, frame.height)
				assertEquals(ComposeColor.Blue, frame.toPixelMap()[319, 179])
			} finally {
				source.release()
			}
		} finally {
			scope.cancel()
		}
	}
}
