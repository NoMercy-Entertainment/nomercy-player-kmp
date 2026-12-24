// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ass

import android.opengl.GLES20
import androidx.annotation.OptIn
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

@OptIn(UnstableApi::class)
class AssOverlayTextureDeviceTest {
	@Test
	fun uploadedTextureMatchesEveryCpuPixelThroughMotionCutsAndSeeks() {
		val display = GlUtil.getDefaultEglDisplay()
		try {
			val context = GlUtil.createEglContext(display)
			try {
				val surface = GlUtil.createFocusedPlaceholderEglSurface(context, display)
				try {
					checkUploadedFrames()
				} finally {
					GlUtil.destroyEglSurface(display, surface)
				}
			} finally {
				GlUtil.destroyEglContext(display, context)
			}
		} finally {
			GlUtil.terminate(display)
		}
	}

	private fun checkUploadedFrames() {
		val app = InstrumentationRegistry.getInstrumentation().targetContext
		val renderer = checkNotNull(AssRenderers.create(AssPlatformContext(app)))
		val overlay = VideoAssOverlay(AssVideoEffect().also { it.renderer = renderer })
		try {
			val width = 320
			val height = 180
			overlay.configure(Size(width, height))
			// The second cue crosses row 128 and no longer overlaps the first.
			renderer.loadTrack(AssDeviceScripts.MOTION.replace("pos(260,30)", "pos(260,122)"))
			val bytes = ByteBuffer.allocateDirect(width * height * Int.SIZE_BYTES).order(ByteOrder.nativeOrder())
			val screen = IntArray(width * height)
			val transparent = IntArray(screen.size)
			for (ms in listOf(980L, 1000L, 1167L, 1499L, 1500L, 1750L, 1501L, 1000L, 980L)) {
				val us = ms * 1000
				val texture = overlay.getTextureId(us)
				val fbo = GlUtil.createFboForTexture(texture)
				try {
					GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo)
					bytes.clear()
					GLES20.glReadPixels(0, 0, width, height, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, bytes)
					GlUtil.checkGlError()
					bytes.rewind()
					bytes.asIntBuffer().get(screen)
				} finally {
					GlUtil.deleteFbo(fbo)
				}
				val expected = overlay.present(us) { it } ?: transparent
				assertEquals(ms in 1000L until 1750L, expected.any { it != 0 })
				assertArrayEquals("Texture at $ms ms", expected, screen)
			}
		} finally {
			try {
				overlay.release()
			} finally {
				renderer.release()
			}
		}
	}

	@Test
	fun textureUpdatesClearOldInkAfterSkippedPreviewsAndClipTheLastBand() {
		val width = 64
		val height = 201
		val texture = IntArray(width * height) { -1 }
		val bands = AssTextureBands(width, height)
		fun upload(pixels: IntArray?): Int {
			var count = 0
			bands.upload(pixels) { x, y, w, h, rgba ->
				count += w * h
				for (row in y until y + h) rgba.get(texture, row * width + x, w)
			}
			assertTrue(texture.contentEquals(pixels ?: IntArray(width * height)))
			return count
		}
		assertEquals(width * height, upload(null))
		bands.cover(-5, -5, 6, 6)
		bands.cover(63, 200, 30, 30)
		val first = IntArray(width * height)
		first[0] = 123
		first[first.lastIndex] = 456
		assertEquals(2, upload(first))
		bands.clear()
		bands.cover(2, 67, 10, 5) // prepared, then discarded on seek
		bands.clear()
		bands.cover(10, 140, 1, 1)
		upload(IntArray(width * height).apply { this[140 * width + 10] = 42 })
		bands.clear()
		assertEquals(1, upload(null))
		assertEquals(0, upload(null))
	}
}
