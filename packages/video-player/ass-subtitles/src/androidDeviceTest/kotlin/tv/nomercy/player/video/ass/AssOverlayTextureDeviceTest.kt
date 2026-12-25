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
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import tv.nomercy.player.video.subtitles.AssRenderer
import java.nio.ByteBuffer
import java.nio.ByteOrder

private const val WIDTH = 320
private const val HEIGHT = 180
private const val MICROS_PER_MILLI = 1000L
private val SIGN_MS = 1000L until 1750L
private val VISITED_MS = listOf(980L, 1000L, 1167L, 1499L, 1500L, 1750L, 1501L, 1000L, 980L)

// The second cue crosses row 128 and no longer overlaps the first.
private val SCRIPT = AssDeviceScripts.MOTION.replace("pos(260,30)", "pos(260,122)")

@OptIn(UnstableApi::class)
class AssOverlayTextureDeviceTest {
	private val bytes = ByteBuffer.allocateDirect(WIDTH * HEIGHT * Int.SIZE_BYTES).order(ByteOrder.nativeOrder())

	@Test
	fun theCompositedTextureMatchesEveryCpuPixelThroughMotionCutsAndSeeks(): Unit =
		withGl { assertTextureMatchesCpu(compositedRenderer()) }

	@Test
	fun theDirectTextureMatchesEveryCpuPixelThroughMotionCutsAndSeeks(): Unit =
		withGl { assertTextureMatchesCpu(nativeRenderer()) }

	private fun withGl(check: () -> Unit) {
		val display = GlUtil.getDefaultEglDisplay()
		try {
			val context = GlUtil.createEglContext(display)
			GlUtil.createFocusedPlaceholderEglSurface(context, display)
			check()
		} finally {
			GlUtil.terminate(display)
		}
	}

	private fun assertTextureMatchesCpu(renderer: AssRenderer) {
		val reference = compositedRenderer()
		val drawn = overlayOf(renderer)
		val expected = overlayOf(reference)
		try {
			for (ms in VISITED_MS) {
				val us = ms * MICROS_PER_MILLI
				val cpu = checkNotNull(expected.present(us) { it?.copyOf() ?: IntArray(WIDTH * HEIGHT) })
				assertEquals(ms in SIGN_MS, cpu.any { it != 0 })
				assertArrayEquals("Texture at $ms ms", cpu, texturePixels(drawn.getTextureId(us)))
			}
		} finally {
			drawn.release()
			expected.release()
			renderer.release()
			reference.release()
		}
	}

	private fun overlayOf(renderer: AssRenderer): VideoAssOverlay {
		renderer.loadTrack(SCRIPT)
		val effect = AssVideoEffect(Long.MAX_VALUE).also { it.renderer = renderer }
		return VideoAssOverlay(effect).also { it.configure(Size(WIDTH, HEIGHT)) }
	}

	private fun texturePixels(texture: Int): IntArray {
		val fbo = GlUtil.createFboForTexture(texture)
		try {
			GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo)
			bytes.clear()
			GLES20.glReadPixels(0, 0, WIDTH, HEIGHT, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, bytes)
			GlUtil.checkGlError()
			bytes.rewind()
			return IntArray(WIDTH * HEIGHT).also { bytes.asIntBuffer().get(it) }
		} finally {
			GlUtil.deleteFbo(fbo)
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
