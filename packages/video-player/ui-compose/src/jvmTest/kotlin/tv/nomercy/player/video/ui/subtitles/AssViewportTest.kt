// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.subtitles

import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import tv.nomercy.player.video.subtitles.AssFrameCompositor
import tv.nomercy.player.video.subtitles.AssImage
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AssViewportTest {
	@Test
	fun movingMasksMatchTheWholePictureEvenAtClippedEdges() {
		val target = IntSize(320, 180)
		val viewport = AssViewport()
		val full = AssFrameCompositor()
		val small = AssFrameCompositor()
		val pixels = IntArray(target.width * target.height)
		for (x in -20..310 step 5) {
			val images = listOf(mask(x, 12), mask(x + 8, 18))
			val runs = viewport.fit(images, target)
			val size = viewport.size
			val offset = viewport.origin
			val cropped = small.composite(runs, size.width, size.height)
			val expected = full.composite(images, target.width, target.height)
			pixels.fill(0)
			for (row in 0 until size.height) {
				val start = row * size.width
				val destination = (offset.y + row) * target.width + offset.x
				cropped.copyInto(pixels, destination, start, start + size.width)
			}
			assertContentEquals(expected, pixels, "sign at $x")
		}
		assertTrue(viewport.fit(emptyList(), target).isEmpty())
	}

	@Test
	fun aFullScreenOpeningDoesNotMakeEverySignAFullScreenUpload() {
		val target = IntSize(1920, 1080)
		val viewport = AssViewport()
		viewport.fit(listOf(mask(0, 0), mask(1896, 1056)), target)
		assertEquals(target, viewport.size)
		repeat(8) { viewport.fit(listOf(mask(400 + it, 300)), target) }
		assertEquals(IntSize(64, 64), viewport.size)
		assertEquals(IntOffset(407, 300), viewport.origin)
		val smaller = IntSize(48, 36)
		viewport.fit(listOf(mask(0, 0)), smaller)
		assertEquals(smaller, viewport.size)
	}

	private fun mask(
		x: Int,
		y: Int,
	): AssImage = AssImage(x, y, SIDE, SIDE, SIDE, COLOUR, ByteArray(SIDE * SIDE) { it.toByte() })

	private companion object {
		const val SIDE = 24
		const val COLOUR = 0x30405020
	}
}
