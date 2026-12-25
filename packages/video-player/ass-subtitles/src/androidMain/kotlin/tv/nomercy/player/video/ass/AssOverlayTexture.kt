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
import tv.nomercy.libass.AssFrame
import tv.nomercy.libass.DirectAssSurface
import java.nio.ByteBuffer

private const val MICROS_PER_MILLI = 1000L
private const val RED_AND_ALPHA_MASK = 0x00ff00ff
private const val SWAPPED_MASK = 0xff00
private const val SWAP_BITS = 16

// libass uses RRGGBB plus inverse alpha. Android stores RGBA bytes, whereas
// the compositor produces ARGB ints. Swap once per run before blending.
internal fun androidRunColor(color: Int): Int =
	(color and RED_AND_ALPHA_MASK) or
		((color ushr SWAP_BITS) and SWAPPED_MASK) or
		((color and SWAPPED_MASK) shl SWAP_BITS)

@OptIn(UnstableApi::class)
internal class AssOverlayTexture(
	private val size: Size,
) {
	var texture: Int = 0
		private set
	private var bands: AssTextureBands? = null
	var pixels: IntArray? = null
		private set
	private var dirty = false

	fun resetFallback() {
		bands = null
		pixels = null
		dirty = true
	}

	fun release() {
		if (texture != 0) GlUtil.deleteTexture(texture)
		texture = 0
		resetFallback()
	}

	fun renderFallback(
		frames: AssVideoEffect,
		us: Long,
		reusable: Boolean,
	): Boolean {
		val renderer = frames.renderer
		// A busy renderer returns an unchanged empty frame. A missed preview must be retried by
		// GL. If that draw also misses, clear the old cue and rebuild on the next result.
		val dropped = renderer?.droppedRenders() ?: 0L
		val frame = renderer?.render(us / MICROS_PER_MILLI)
		val missed = frame?.changed == false && frame.images.isEmpty() && renderer.droppedRenders() != dropped
		val keepsPicture = reusable && !missed
		if (keepsPicture && frame?.changed == false) return true
		if (frame == null || frame.images.isEmpty()) {
			clearPicture()
			return !missed
		}
		composite(frames, frame)
		return true
	}

	private fun clearPicture() {
		dirty = dirty || pixels != null
		pixels = null
		bands?.clear()
	}

	private fun composite(
		frames: AssVideoEffect,
		frame: AssFrame,
	) {
		val region = bands()
		region.clear()
		val runs =
			frame.images.map {
				region.cover(it.x, it.y, it.width, it.height)
				it.copy(colour = androidRunColor(it.colour))
			}
		pixels = frames.compositor.composite(runs, size.width, size.height)
		dirty = true
	}

	private fun bands(): AssTextureBands = bands ?: AssTextureBands(size.width, size.height).also { bands = it }

	fun upload(
		surface: DirectAssSurface?,
		allowMotionCache: Boolean,
	): Int {
		if (texture == 0) {
			texture = GlUtil.createTexture(size.width, size.height, false)
			dirty = true
		}
		if (surface != null) {
			uploadSurface(surface, allowMotionCache)
			dirty = false
		} else if (dirty) {
			uploadBands()
			dirty = false
		}
		return texture
	}

	private fun uploadBands() {
		bind()
		bands().upload(pixels, verify = { GlUtil.checkGlError() }) { x, y, width, height, rgba ->
			GLES20.glTexSubImage2D(
				GLES20.GL_TEXTURE_2D,
				0,
				x,
				y,
				width,
				height,
				GLES20.GL_RGBA,
				GLES20.GL_UNSIGNED_BYTE,
				rgba,
			)
		}
	}

	private fun uploadSurface(
		surface: DirectAssSurface,
		allowMotionCache: Boolean,
	) {
		var bound = false
		val write = { x: Int, y: Int, width: Int, height: Int, bytes: ByteBuffer ->
			if (!bound) {
				bind()
				bound = true
			}
			GLES20.glTexSubImage2D(
				GLES20.GL_TEXTURE_2D,
				0,
				x,
				y,
				width,
				height,
				GLES20.GL_RGBA,
				GLES20.GL_UNSIGNED_BYTE,
				bytes,
			)
			GlUtil.checkGlError()
		}
		if (allowMotionCache) {
			surface.uploadPacked(write)
		} else {
			surface.upload { y, count, bytes -> write(0, y, size.width, count, bytes) }
		}
	}

	private fun bind(): Unit = GlUtil.bindTexture(GLES20.GL_TEXTURE_2D, texture, GLES20.GL_LINEAR)
}
