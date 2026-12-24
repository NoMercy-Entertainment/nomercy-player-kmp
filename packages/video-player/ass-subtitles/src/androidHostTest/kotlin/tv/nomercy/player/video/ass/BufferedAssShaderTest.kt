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
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlShaderProgram
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BufferedAssShaderTest {
    @Test
    fun seekRestoresExactlyTheBoundedNumberOfInputSlots() {
        for ((lowRam, capacity) in listOf(true to 2, false to 3)) {
            val shader = BufferedAssShader(RecordingOverlay(), lowRam)
            var slots = 0
            var flushes = 0
            try {
                shader.setInputListener(object : GlShaderProgram.InputListener {
                    override fun onReadyToAcceptInputFrame() {
                        slots++
                    }

                    override fun onFlush() {
                        slots = 0
                        flushes++
                    }
                })
                assertEquals(capacity, slots)
                repeat(5) {
                    shader.flush()
                    assertEquals(capacity, slots)
                }
                assertEquals(5, flushes)
            } finally {
                shader.release()
            }
        }
    }

    @Test
    fun resolutionChangeAndBackwardSeekKeepTheExactTextureAndTimestamp() {
        val overlay = RecordingOverlay()
        val mainThread = AssGlScheduling(threadId = { 1 }, processId = { 1 })
        val shader = BufferedAssShader(overlay, lowRam = false, scheduling = mainThread)
        try {
            assertEquals(Size(1920, 1080), shader.configure(1920, 1080))
            shader.drawFrame(11, 7_507_500)
            shader.flush()
            assertEquals(Size(1280, 720), shader.configure(1280, 720))
            shader.drawFrame(19, 2_002_000)
            shader.drawFrame(23, 2_043_708)
            assertEquals(
                listOf(11 to 7_507_500L, 19 to 2_002_000L, 23 to 2_043_708L),
                overlay.draws,
            )
        } finally {
            shader.release()
        }
        assertEquals(1, overlay.releases)
    }

    @Test
    fun displaySchedulingIsScopedToTheDedicatedWorkerAndRestoresItsPriorityOnce() {
        var current = 0
        val changes = mutableListOf<Pair<Int, Int>>()
        val scheduling = AssGlScheduling({ 7 }, { 1 }, { current }) { tid, priority ->
            changes.add(tid to priority)
            current = priority
        }
        scheduling.start()
        scheduling.start()
        scheduling.stop()
        scheduling.stop()
        assertEquals(listOf(7 to android.os.Process.THREAD_PRIORITY_DISPLAY, 7 to 0), changes)
    }

    @Test
    fun displaySchedulingPreservesTheMainThreadAndHigherPriorityWorkers() {
        val changes = mutableListOf<Int>()
        for ((tid, current) in listOf(1 to 0, 7 to -10, 7 to android.os.Process.THREAD_PRIORITY_DISPLAY)) {
            val scheduling = AssGlScheduling({ tid }, { 1 }, { current }) { _, priority -> changes.add(priority) }
            scheduling.start()
            scheduling.stop()
        }
        assertEquals(emptyList<Int>(), changes)
    }

    @Test
    fun refusedDisplaySchedulingAndExternalChangesLeavePlaybackAlone() {
        var current = 0
        val denied = AssGlScheduling({ 7 }, { 1 }, { current }) { _, _ -> throw SecurityException() }
        denied.start()
        denied.stop()
        val scheduling = AssGlScheduling({ 7 }, { 1 }, { current }) { _, value -> current = value }
        scheduling.start()
        current = -10
        scheduling.stop()
        assertEquals(-10, current)
    }

    private class RecordingOverlay : BaseGlShaderProgram(false, 1) {
        val draws = mutableListOf<Pair<Int, Long>>()
        var releases = 0

        override fun configure(inputWidth: Int, inputHeight: Int) = Size(inputWidth, inputHeight)

        override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
            draws.add(inputTexId to presentationTimeUs)
        }

        override fun release() {
            releases++
            super.release()
        }
    }
}
