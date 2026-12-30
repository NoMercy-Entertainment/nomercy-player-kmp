// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import tv.nomercy.libass.AssFrameCompositor
import tv.nomercy.libass.AssImage
import tv.nomercy.player.video.Stretching
import tv.nomercy.player.video.ui.chrome.RecordingVideoBackend
import tv.nomercy.player.video.ui.subtitles.AssDrawing
import tv.nomercy.player.video.ui.subtitles.AssPictureSurface
import tv.nomercy.player.video.ui.subtitles.DisplayOverlay
import tv.nomercy.player.video.ui.subtitles.PublishedOverlay
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RestPictureJvmTest {
	private val surface = VideoSurface(RecordingVideoBackend())

	private fun movie(
		width: Int,
		height: Int,
		pixel: (Int) -> Int = { GREEN },
	) {
		val bytes = ByteBuffer.allocateDirect(width * height * Int.SIZE_BYTES).order(ByteOrder.LITTLE_ENDIAN)
		repeat(width * height) { bytes.putInt(pixel(it % width)) }
		surface.sink.format(width, height)
		surface.sink.display(bytes.rewind())
	}

	private fun ImageComposeScene.pixels(): PixelMap = render().use { it.toComposeImageBitmap().toPixelMap() }

	// picture/aspect
	@Test
	fun cropFillsTheSquareAndKeepsTheMiddleHalfOfAWideMovie() {
		movie(160, 80) { x -> if (x in 60 until 100) RED else GREEN }
		val scene = ImageComposeScene(160, 160) { PlayerSurface(surface, Modifier.fillMaxSize(), Stretching.ExactFit) }
		try {
			val pixels = scene.pixels()
			for (row in listOf(0, 80, 159)) {
				assertEquals(Color.Green, pixels[0, row])
				assertEquals(Color.Green, pixels[159, row])
				assertTrue((0 until 160).count { pixels[it, row].red > 0.5f } in 79..81)
			}
		} finally {
			scene.close()
		}
	}

	// picture/portrait
	@Test
	fun aPortraitMovieReachesAllFourCornersOfATallPlayer() {
		movie(90, 160) { x -> if (x < 45) RED else GREEN }
		val scene = ImageComposeScene(180, 320) { PlayerSurface(surface, Modifier.fillMaxSize()) }
		try {
			val pixels = scene.pixels()
			for (row in listOf(0, 319)) {
				assertEquals(Color.Red, pixels[0, row])
				assertEquals(Color.Green, pixels[179, row])
			}
		} finally {
			scene.close()
		}
	}

	// picture/rotation
	@Test
	fun rotatingTheViewportKeepsTheSameFrameCentered() {
		movie(100, 100)
		val portrait = mutableStateOf(false)
		val scene =
			ImageComposeScene(200, 200) {
				Box(Modifier.fillMaxSize()) {
					val bounds = if (portrait.value) Modifier.size(100.dp, 200.dp) else Modifier.size(200.dp, 100.dp)
					PlayerSurface(surface, bounds)
				}
			}
		try {
			val wide = scene.pixels()
			assertEquals((50..149).toList(), (0 until 200).filter { wide[it, 50] == Color.Green })
			portrait.value = true
			val tall = scene.pixels()
			assertEquals((50..149).toList(), (0 until 200).filter { tall[50, it] == Color.Green })
		} finally {
			scene.close()
		}
	}

	private fun overMovie(vararg images: AssImage): PixelMap {
		movie(16, 16)
		val drawing = AssDrawing(AssFrameCompositor(), AssPictureSurface())
		val overlay = runBlocking { drawing.composite(images.toList(), IntSize(16, 16), replacePending = false) }
		val painted = MutableStateFlow(0)
		val scene =
			ImageComposeScene(16, 16) {
				Box {
					PlayerSurface(surface, Modifier.fillMaxSize())
					with(drawing) { DisplayOverlay({ PublishedOverlay(1, overlay) }, painted, Stretching.Uniform, null) }
				}
			}
		try {
			return scene.pixels()
		} finally {
			scene.close()
		}
	}

	// picture/overlay-blend
	@Test
	fun transparentAndHalfCoveredPixelsKeepTheMovieUnderneath() {
		val pixels = overMovie(AssImage(4, 4, 3, 1, 3, RED_IN_ASS, byteArrayOf(0, -128, -1)))
		assertEquals(Color.Green, pixels[4, 4])
		assertEquals(Color.Red, pixels[6, 4])
		assertMix(pixels[5, 4], red = 0.5f, green = 0.5f, blue = 0f)
	}

	// picture/layer-order
	@Test
	fun twoTranslucentImagesBlendInTheOrderSupplied() {
		val red = AssImage(4, 4, 1, 1, 1, RED_IN_ASS, byteArrayOf(-128))
		val blue = AssImage(4, 4, 1, 1, 1, BLUE_IN_ASS, byteArrayOf(-128))
		assertMix(overMovie(red, blue)[4, 4], red = 0.25f, green = 0.25f, blue = 0.5f)
		assertMix(overMovie(blue, red)[4, 4], red = 0.5f, green = 0.25f, blue = 0.25f)
	}

	private fun assertMix(
		pixel: Color,
		red: Float,
		green: Float,
		blue: Float,
	) {
		assertEquals(red, pixel.red, CHANNEL_TOLERANCE)
		assertEquals(green, pixel.green, CHANNEL_TOLERANCE)
		assertEquals(blue, pixel.blue, CHANNEL_TOLERANCE)
	}

	private companion object {
		const val RED = -65536
		const val GREEN = -16711936
		const val RED_IN_ASS = -16777216
		const val BLUE_IN_ASS = 0x0000ff00
		const val CHANNEL_TOLERANCE = 0.01f
	}
}
