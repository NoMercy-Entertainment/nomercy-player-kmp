// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ass

import android.graphics.Color
import androidx.annotation.OptIn
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import tv.nomercy.player.video.subtitles.AssFrame
import tv.nomercy.player.video.subtitles.AssRenderer

@OptIn(UnstableApi::class)
class VideoAssOverlayDeviceTest {
	private val work = ArrayDeque<Runnable>()

	private fun nativeRenderer(): AssRenderer =
		checkNotNull(
			AssRenderers.create(AssPlatformContext(InstrumentationRegistry.getInstrumentation().targetContext)),
		)

	@Test
	fun videoFramesFollowScriptBoundariesSeeksAndClearWithoutSharingTextures() {
		val renderer = nativeRenderer()
		try {
			val source = AssVideoEffect()
			val active = VideoAssOverlay(source)
			val standby = VideoAssOverlay(source)
			active.configure(Size(320, 180))
			standby.configure(Size(640, 360))
			fun androidRunPixel(rgba: Int): Int =
				(rgba and 0xff00ff00.toInt()) or ((rgba and 0xff) shl 16) or ((rgba ushr 16) and 0xff)
			fun pixel(us: Long) = active.present(us) { it?.first()?.let(::androidRunPixel) ?: 0 }
			assertEquals(0, pixel(8_030_000))
			source.renderer = renderer
			renderer.loadTrack(AssDeviceScripts.BOUNDARIES)
			assertEquals(Color.RED, pixel(8_079_999))
			assertEquals(Color.BLUE, pixel(8_080_000))
			standby.present(8_130_000) {
				val preRoll = checkNotNull(it)
				assertEquals(640 * 360, preRoll.size)
				assertEquals(Color.GREEN, preRoll[180 * 640 + 320])
			}
			assertEquals(Color.GREEN, pixel(8_130_000))
			assertEquals(320 * 180, active.present(8_130_000) { checkNotNull(it).size })
			assertEquals(0, pixel(8_180_000))
			assertEquals(Color.RED, pixel(8_030_000))
			renderer.loadTrack("")
			source.invalidate()
			assertEquals(0, pixel(8_030_000))
			source.renderer = null
			assertEquals(0, standby.present(8_130_000) { it?.first() ?: 0 })
		} finally {
			renderer.release()
		}
	}

	@Test
	fun codecMaySubmitFramesBeforeGlKnowsTheSizeOrWhileAnEarlierHintIsMissing() {
		val native = nativeRenderer()
		val times = mutableListOf<Long>()
		val source = AssVideoEffect()
		val overlay = VideoAssOverlay(source) { work.addLast(it) }
		try {
			native.loadTrack(AssDeviceScripts.BOUNDARIES)
			source.renderer = object : AssRenderer by native {
				override fun render(timeMillis: Long): AssFrame? {
					times.add(timeMillis)
					return native.render(timeMillis)
				}
			}
			overlay.prepareFrame(8_030_000)
			overlay.prepareFrame(8_080_000)
			work.removeFirst().run()
			assertTrue(times.isEmpty())
			overlay.configure(Size(320, 180))
			work.removeFirst().run()
			assertEquals(listOf(8030L), times)
			overlay.present(8_030_000) { assertTrue(it != null) }
			work.removeFirst().run()
			assertEquals(listOf(8030L, 8080L), times)
			overlay.present(8_080_000) { assertTrue(it != null) }
			assertEquals(2, times.size)

			overlay.prepareFrame(8_180_000)
			overlay.present(8_130_000) { assertEquals(Color.GREEN, it?.first()) }
			work.removeFirst().run()
			assertEquals(8180L, times.last())
			overlay.present(8_180_000) { assertTrue(it == null) }
			assertEquals(4, times.size)
			repeat(12) { overlay.prepareFrame(9_000_000L + it * 40_000L) }
			overlay.prepareFrame(8_030_000)
			work.removeFirst().run()
			assertEquals(8030L, times.last())
			assertTrue(work.isEmpty())
		} finally {
			source.renderer = null
			overlay.release()
			native.release()
		}
	}

	@Test
	fun busyRendererNeverReusesAnOldCueForTheNextFrame() {
		val native = nativeRenderer()
		val frames = AssVideoEffect()
		val overlay = VideoAssOverlay(frames) { work.addLast(it) }
		var busy = false
		var drops = 0L
		fun rgba(us: Long) = overlay.present(us) { it?.first() ?: 0 }
		try {
			native.loadTrack(AssDeviceScripts.BOUNDARIES)
			frames.renderer = object : AssRenderer by native {
				override fun droppedRenders(): Long = drops

				override fun render(timeMillis: Long): AssFrame? {
					if (!busy) return native.render(timeMillis)
					drops++
					return AssFrame(emptyList(), changed = false)
				}
			}
			overlay.configure(Size(320, 180))
			assertEquals(0xff0000ff.toInt(), rgba(8_030_000))

			// A locked font/track operation can finish between the CPU preview
			// and GL asking for that exact PTS. Retry instead of showing red.
			busy = true
			overlay.prepareFrame(8_080_000)
			work.removeFirst().run()
			busy = false
			assertEquals(0xffff0000.toInt(), rgba(8_080_000))
			assertEquals(1L, drops)

			// If still locked at draw time, retire blue. On recovery even a
			// native unchanged result has to repopulate the blank texture.
			busy = true
			assertEquals(0, rgba(8_081_000))
			busy = false
			assertEquals(0xffff0000.toInt(), rgba(8_081_000))
			busy = true
			assertEquals(0, rgba(8_180_000))
			busy = false
			assertEquals(0, rgba(8_180_000))
			assertEquals(3L, drops)
		} finally {
			frames.renderer = null
			overlay.release()
			native.release()
		}
	}

	@Test
	fun latePreparationNeverOverwritesASeekOrNewTrack() {
		val renderer = nativeRenderer()
		val source = AssVideoEffect().also { it.renderer = renderer }
		val overlay = VideoAssOverlay(source) { work.addLast(it) }
		fun rgba(us: Long) = overlay.present(us) { it?.first() ?: 0 }
		try {
			renderer.loadTrack(AssDeviceScripts.BOUNDARIES)
			overlay.configure(Size(320, 180))
			overlay.prepareFrame(8_030_000)
			overlay.prepareFrame(8_080_000)
			assertEquals(1, work.size)
			work.removeFirst().run()
			assertEquals(0xffff0000.toInt(), rgba(8_080_000)) // blue in native RGBA order
			overlay.prepareFrame(8_130_000)
			assertEquals(0xff0000ff.toInt(), rgba(8_030_000))
			work.removeFirst().run()
			assertEquals(0xff0000ff.toInt(), rgba(8_030_000))
			overlay.prepareFrame(8_080_000)
			work.removeFirst().run()
			renderer.loadTrack("")
			source.invalidate()
			assertEquals(0, rgba(8_080_000))
			overlay.prepareFrame(8_130_000)
			overlay.release()
			work.removeFirst().run()
			assertTrue(work.isEmpty())
		} finally {
			source.renderer = null
			renderer.release()
		}
	}
}
