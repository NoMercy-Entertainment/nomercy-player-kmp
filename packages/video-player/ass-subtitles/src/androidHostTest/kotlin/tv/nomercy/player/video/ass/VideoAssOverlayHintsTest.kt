// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ass

import androidx.annotation.OptIn
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import tv.nomercy.player.video.subtitles.AssFrame
import tv.nomercy.player.video.subtitles.AssImage
import tv.nomercy.player.video.subtitles.AssRenderer

@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VideoAssOverlayHintsTest {
    private val work = ArrayDeque<Runnable>()
    private val renders = mutableListOf<Long>()
    private val source = AssVideoEffect().apply {
        renderer = object : AssRenderer {
            override fun addFont(name: String, data: ByteArray) = Unit
            override fun clearFonts() = Unit
            override fun loadTrack(assContent: String) = Unit
            override fun frameSize(width: Int, height: Int) = Unit
            override fun storageSize(width: Int, height: Int) = Unit
            override fun storageSize() = null
            override fun release() = Unit
            override fun render(timeMillis: Long): AssFrame {
                renders.add(timeMillis)
                val images = if (timeMillis == 58685L) {
                    listOf(AssImage(0, 0, 1, 1, 1, 0x00ff0000, byteArrayOf(-1)))
                } else {
                    emptyList()
                }
                return AssFrame(images, changed = true)
            }
        }
    }
    private val overlay = VideoAssOverlay(source) { work.addLast(it) }

    @Test
    fun forwardSeekDiscardsOldHintsAndInvalidatesAnIdenticalTimestamp() {
        overlay.configure(Size(320, 180))
        overlay.prepareFrame(58_685_000)
        work.removeFirst().run()
        overlay.prepareFrame(58_726_000)
        overlay.preview.resetSamples()
        overlay.present(58_685_000) { assertEquals(0xff00ff00.toInt(), it?.first()) }
        assertEquals(listOf(58685L, 58685L), renders)
        assertTrue(work.isEmpty())
        overlay.prepareFrame(58_726_000)
        overlay.preview.resetSamples()
        overlay.prepareFrame(71_000_000)
        work.removeFirst().run()
        overlay.present(71_000_000) { assertTrue(it == null) }
        assertEquals(listOf(58685L, 58685L, 71000L), renders)
        assertTrue(work.isEmpty())
        overlay.release()
    }

    @Test
    fun earlierGlFramesDoNotStartTheSameFutureDrawRepeatedly() {
        overlay.configure(Size(320, 180))
        overlay.prepareFrame(58_685_000)
        work.removeFirst().run()
        overlay.prepareFrame(58_726_000)
        for (ms in listOf(58518L, 58560L, 58601L, 58643L)) {
            overlay.present(ms * 1000) { assertTrue(it == null) }
            assertTrue("Another preview of 58685 after $ms", work.isEmpty())
        }
        // The GL draw for 58685 still runs even if its preview was overwritten.
        overlay.present(58_685_000) { assertEquals(0xff00ff00.toInt(), it?.first()) }
        assertEquals(1, work.size)
        work.removeFirst().run()
        overlay.present(58_726_000) { assertTrue(it == null) }
        assertEquals(listOf(58685L, 58518L, 58560L, 58601L, 58643L, 58685L, 58726L), renders)
        assertTrue(work.isEmpty())
        overlay.release()
    }

    @Test
    fun aDecoderBurstKeepsContiguousHintsAndOnlyOnePendingWorker() {
        overlay.configure(Size(320, 180))
        val burst = listOf(58434L, 58476L, 58518L, 58560L, 58601L, 58643L, 58685L, 58726L,
            58768L, 58810L, 58851L, 58893L)
        for (ms in burst) repeat(4) { overlay.prepareFrame(ms * 1000) }
        for (ms in burst) {
            assertEquals("Pending work for $ms", 1, work.size)
            work.removeFirst().run()
            overlay.present(ms * 1000) { assertEquals(ms == 58685L, it != null) }
        }
        assertEquals(burst, renders)
        assertTrue(work.isEmpty())
        overlay.release()
    }

    @Test
    fun seekAndResizeReplaceAttemptedHintsEvenAfterOverflow() {
        overlay.configure(Size(320, 180))
        repeat(96) { overlay.prepareFrame(10_000_000L + it * 40_000L) }
        assertEquals(1, work.size)
        work.removeFirst().run()
        overlay.prepareFrame(1_000_000)
        work.removeFirst().run()
        overlay.configure(Size(640, 360))
        work.removeFirst().run()
        overlay.present(1_000_000) {}
        assertEquals(listOf(10000L, 1000L, 1000L), renders)
        assertTrue(work.isEmpty())
        overlay.release()
    }
}
