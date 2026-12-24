// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ass

import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AssTextureBandsTest {
    private class Texture(val width: Int, val height: Int) {
        val bands = AssTextureBands(width, height)
        private val gpu = IntArray(width * height) { -1 }
        private val frame = IntArray(width * height)

        fun clear() {
            bands.clear()
            frame.fill(0)
        }

        fun ink(x: Int, y: Int, w: Int, h: Int, value: Int) {
            bands.cover(x, y, w, h)
            for (row in maxOf(0, y) until minOf(height, y + h)) {
                for (col in maxOf(0, x) until minOf(width, x + w)) {
                    frame[row * width + col] = value
                }
            }
        }

        fun upload(blank: Boolean = false): Int {
            var transferred = 0
            bands.upload(if (blank) null else frame) { x, y, w, h, rgba ->
                assertTrue(x >= 0 && y >= 0 && w > 0 && h in 1..64)
                assertTrue(x + w <= width && y + h <= height)
                assertEquals(w * h, rgba.remaining())
                for (row in y until y + h) rgba.get(gpu, row * width + x, w)
                transferred += w * h
            }
            assertArrayEquals(frame, gpu)
            return transferred
        }
    }

    @Test
    fun firstUseInitializesEveryPixelThenClipsBothEdgesOfEachBand() {
        val texture = Texture(1920, 1080)
        texture.ink(200, 61, 400, 6, 1)
        assertEquals(1920 * 1080, texture.upload())
        assertEquals(400 * 6, texture.upload())
        texture.clear()
        texture.ink(0, 1079, 1920, 6, 2)
        assertEquals(400 * 6 + 1920, texture.upload())
        texture.clear()
        assertEquals(1920, texture.upload(blank = true))
        assertEquals(0, texture.upload(blank = true))
    }

    @Test
    fun discardedSeekPreviewDoesNotChangeTheRegionToErase() {
        val texture = Texture(16, 130)
        assertEquals(16 * 130, texture.upload(blank = true))
        texture.ink(1, 2, 4, 3, 5)
        assertEquals(12, texture.upload())
        texture.clear()
        texture.ink(0, 0, 16, 130, 99)
        texture.clear()
        texture.ink(2, 11, 6, 3, 7)
        assertEquals(7 * 12, texture.upload())
        texture.clear()
        assertEquals(18, texture.upload(blank = true))
    }

    @Test
    fun aPartialWriteMustNotLeaveTheSkippedPictureOnTheNextClear() {
        val width = 32
        val height = 130
        val bands = AssTextureBands(width, height)
        val gpu = IntArray(width * height)
        bands.upload(null) { _, _, _, _, _ -> }
        bands.cover(1, 0, 3, 3)
        val frame = IntArray(width * height)
        frame[1] = -1
        assertThrows(IllegalStateException::class.java) {
            bands.upload(frame) { x, y, w, h, rgba ->
                for (row in y until y + h) rgba.get(gpu, row * width + x, w)
                error("Lost acknowledgement after writing the first band")
            }
        }
        assertEquals(-1, gpu[1])
        bands.clear()
        bands.upload(null) { x, y, w, h, rgba ->
            for (row in y until y + h) rgba.get(gpu, row * width + x, w)
        }
        assertArrayEquals(IntArray(width * height), gpu)
    }

    @Test
    fun delayedDriverErrorRebuildsAllRowsOnceEvenWhenTheNextCueMoves() {
        val width = 1920
        val height = 131
        val gpu = IntArray(width * height)
        val frame = IntArray(width * height)
        val bands = AssTextureBands(width, height)
        fun upload(pixels: IntArray?): Int {
            var count = 0
            bands.upload(pixels) { x, y, w, h, rgba ->
                for (row in y until y + h) rgba.get(gpu, row * width + x, w)
                count += w * h
            }
            return count
        }

        bands.cover(0, 0, width, height)
        frame.fill(-1)
        upload(frame)
        bands.clear()
        var writes = 0
        assertThrows(IllegalStateException::class.java) {
            bands.upload(null, verify = { error("Driver rejected a clear") }) { x, y, w, h, rgba ->
                // The driver accepted the first and final bands only.
                if (writes++ != 1) {
                    for (row in y until y + h) rgba.get(gpu, row * width + x, w)
                }
            }
        }
        assertEquals(3, writes)
        assertEquals(-1, gpu[64 * width])
        bands.clear()
        frame.fill(0)
        frame[width + 4] = 42
        bands.cover(4, 1, 1, 1)
        assertEquals(width * height, upload(frame))
        assertArrayEquals(frame, gpu)
        bands.clear()
        assertEquals(1, upload(null))
        assertArrayEquals(IntArray(width * height), gpu)
        assertEquals(0, upload(null))
    }

    @Test
    fun clearingBandsOfDifferentWidthsReusesOnlyTransparentPixels() {
        val texture = Texture(1920, 257)
        texture.upload(blank = true)
        val widths = listOf(71, 1, 1919, 64, 1900)
        for ((band, width) in widths.withIndex()) texture.ink(1, band * 64, width, 64, -1)
        val transferred = texture.upload()
        texture.clear()
        assertEquals(transferred, texture.upload(blank = true))
        assertEquals(0, texture.upload(blank = true))
    }

    @Test
    fun clippedMovesAndRepeatedClearsRebuildExactTexture() {
        val random = Random(17473)
        for (height in listOf(1, 63, 64, 65, 127, 128, 129, 211)) {
            val texture = Texture(93, height)
            repeat(80) { frame ->
                texture.clear()
                val blank = frame % 7 == 0
                if (!blank) {
                    repeat(random.nextInt(1, 8)) {
                        texture.ink(
                            random.nextInt(-40, 100), random.nextInt(-70, height + 10),
                            random.nextInt(1, 130), random.nextInt(1, 95), random.nextInt(),
                        )
                    }
                }
                if (frame % 5 != 3) texture.upload(blank)
            }
        }
    }
}
