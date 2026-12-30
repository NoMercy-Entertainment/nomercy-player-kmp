// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.subtitles

import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.test.runTest
import tv.nomercy.libass.AssFrameCompositor
import tv.nomercy.libass.AssRenderer
import tv.nomercy.libass.AssSize
import kotlin.test.Test
import kotlin.test.assertEquals

class SubtitleFramesJvmTest {
	// subtitles/layout-before-decoder-size
	@Test
	fun theScriptFitsThePictureUntilTheDecoderSuppliesItsSize() =
		runTest {
			val renderer =
				object : AssRenderer by BurstRenderer() {
					override fun storageSize(): AssSize = AssSize(1280, 720)
				}
			val drawing = AssDrawing(AssFrameCompositor(), AssPictureSurface())
			val geometry = Geometry()
			val feed = AssFeed(positionMs = { 0L }, frames = null)
			renderer.syncGeometry(drawing, IntSize(320, 640), feed, geometry)
			assertEquals(IntSize(320, 180), geometry.target)
			renderer.syncGeometry(drawing, IntSize(960, 360), feed, geometry)
			assertEquals(IntSize(640, 360), geometry.target)
		}
}
