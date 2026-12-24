// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ass

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.IntBuffer

private const val ROWS = 64
private const val ZERO_BLOCK = 4096

// Every surface reads the same transparent pixels. Keep one small block
// instead of a second full-width staging band per decoder.
private val zeros = IntArray(ZERO_BLOCK)

// A counter near the top and dialogue near the bottom can be separated by almost an entire
// screen. Transfer their occupied spans independently. The previous spans belong to the last
// GPU upload, never a skipped CPU preview.
internal class AssTextureBands(
	private val width: Int,
	private val height: Int,
) {
	private val count = (height + ROWS - 1) / ROWS
	private val left = IntArray(count) { width }
	private val right = IntArray(count)
	private val top = IntArray(count) { height }
	private val bottom = IntArray(count)
	private val previousLeft = IntArray(count)
	private val previousRight = IntArray(count)
	private val previousTop = IntArray(count)
	private val previousBottom = IntArray(count)
	private val buffer =
		ByteBuffer
			.allocateDirect(width * ROWS * Int.SIZE_BYTES)
			.order(ByteOrder.nativeOrder())
			.asIntBuffer()

	init {
		// A new GL texture has undefined contents.
		invalidateUpload()
	}

	private fun invalidateUpload() {
		for (band in 0 until count) {
			previousLeft[band] = 0
			previousRight[band] = width
			previousTop[band] = band * ROWS
			previousBottom[band] = minOf(height, (band + 1) * ROWS)
		}
	}

	fun clear() {
		left.fill(width)
		right.fill(0)
		top.fill(height)
		bottom.fill(0)
	}

	fun cover(
		x: Int,
		y: Int,
		w: Int,
		h: Int,
	) {
		val x0 = maxOf(0, x)
		val x1 = minOf(width, x + w)
		val y0 = maxOf(0, y)
		val y1 = minOf(height, y + h)
		if (x1 <= x0 || y1 <= y0) return
		for (band in y0 / ROWS..(y1 - 1) / ROWS) {
			left[band] = minOf(left[band], x0)
			right[band] = maxOf(right[band], x1)
			top[band] = minOf(top[band], maxOf(y0, band * ROWS))
			bottom[band] = maxOf(bottom[band], minOf(y1, (band + 1) * ROWS))
		}
	}

	fun upload(
		pixels: IntArray?,
		verify: () -> Unit = {},
		write: (Int, Int, Int, Int, IntBuffer) -> Unit,
	) {
		var complete = false
		try {
			uploadBands(pixels, write)
			verify()
			complete = true
		} finally {
			// A driver may have applied only part of the batch, including a
			// write that failed. The next frame may already be a different cue.
			if (!complete) invalidateUpload()
		}
	}

	private fun uploadBands(
		pixels: IntArray?,
		write: (Int, Int, Int, Int, IntBuffer) -> Unit,
	) {
		// The GL callback reads the buffer synchronously. A blank image
		// can reuse its transparent prefix for every following band.
		var transparent = 0
		for (band in 0 until count) {
			val dirty = dirtyRegion(band) ?: continue
			buffer.clear()
			if (pixels == null) {
				transparent = stageTransparent(dirty.width * dirty.rows, transparent)
			} else {
				stage(pixels, dirty)
			}
			buffer.flip()
			write(dirty.x, dirty.y, dirty.width, dirty.rows, buffer)
			remember(band)
		}
	}

	// Only the occupied rows, including any old ink that moved or disappeared
	// since the last successful upload.
	private fun dirtyRegion(band: Int): Region? {
		val x = minOf(left[band], previousLeft[band])
		val span = maxOf(right[band], previousRight[band]) - x
		if (span <= 0) return null
		val y = minOf(top[band], previousTop[band])
		return Region(x, y, span, maxOf(bottom[band], previousBottom[band]) - y)
	}

	private fun stageTransparent(
		length: Int,
		staged: Int,
	): Int {
		var transparent = staged
		buffer.position(minOf(length, transparent))
		while (transparent < length) {
			val chunk = minOf(length - transparent, zeros.size)
			buffer.put(zeros, 0, chunk)
			transparent += chunk
		}
		return transparent
	}

	private fun stage(
		pixels: IntArray,
		region: Region,
	) {
		if (region.width == width) {
			buffer.put(pixels, region.y * width, region.width * region.rows)
			return
		}
		for (row in region.y until region.y + region.rows) buffer.put(pixels, row * width + region.x, region.width)
	}

	private fun remember(band: Int) {
		previousLeft[band] = left[band]
		previousRight[band] = right[band]
		previousTop[band] = top[band]
		previousBottom[band] = bottom[band]
	}

	private data class Region(
		val x: Int,
		val y: Int,
		val width: Int,
		val rows: Int,
	)
}
