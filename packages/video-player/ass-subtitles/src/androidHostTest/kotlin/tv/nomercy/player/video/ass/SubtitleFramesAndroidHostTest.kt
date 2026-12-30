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
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import tv.nomercy.libass.AssFrame
import tv.nomercy.libass.AssFrameCompositor
import tv.nomercy.libass.AssImage
import tv.nomercy.libass.AssRenderer

private const val WHITE = -256
private const val OPAQUE: Byte = -1
private const val STEP_US = 42_000L
private const val STEP_MS = 42L
private const val SLOW_NANOS = 168_000_000L
private const val FRAMES_PER_DRAW = 4
private const val PICTURES = 64

@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SubtitleFramesAndroidHostTest {
	// subtitles/android-coverage-stride
	@Test
	fun glyphRowsSkipPaddingAndEndAtTheLastVisibleByte() {
		val bytes = byteArrayOf(OPAQUE, 0, OPAQUE, OPAQUE, 0, OPAQUE, OPAQUE, OPAQUE, OPAQUE, 0)
		val glyph = AssImage(0, 0, 2, 3, 4, WHITE, bytes)
		val pixels = AssFrameCompositor().composite(listOf(glyph), 2, 3)
		assertArrayEquals(intArrayOf(-1, 0, 0, -1, -1, 0), pixels)
	}

	// subtitles/slow-scene-does-not-fall-behind
	@Test
	fun aFourFrameDrawKeepsTheMovingSignWithinOneDrawOfVideo() {
		val scene = SlowSign()
		var shown = -1
		scene.play { index, pixels ->
			if (pixels != null) shown = pixels.indexOfFirst { it != 0 }
			assertTrue("At frame $index the sign showed $shown", shown in maxOf(0, index - FRAMES_PER_DRAW)..index)
		}
	}

	// subtitles/weak-device-keeps-up
	@Test
	fun slowSignsKeepUpdatingWithoutHoldingTheVideoThreadAfterWarmup() {
		val scene = SlowSign()
		val shown = mutableSetOf<Int>()
		scene.play { index, pixels ->
			if (index >= FRAMES_PER_DRAW) assertEquals(0L, scene.videoWaitNanos)
			if (pixels != null) shown += pixels.indexOfFirst { it != 0 }
		}
		assertTrue(shown.size >= PICTURES / FRAMES_PER_DRAW)
		assertTrue(shown.last() >= PICTURES - FRAMES_PER_DRAW)
	}

	private class SlowSign {
		private val work = ArrayDeque<Runnable>()
		private var nanos = 0L
		var videoWaitNanos = 0L
			private set
		private val renderer =
			object : AssRenderer by RecordingRenderer() {
				override fun render(timeMillis: Long): AssFrame {
					nanos += SLOW_NANOS
					val x = (timeMillis / STEP_MS).toInt()
					val sign = AssImage(x, 0, 1, 1, 1, WHITE, byteArrayOf(OPAQUE))
					return AssFrame(listOf(sign), changed = true)
				}
			}

		fun play(inspect: (Int, IntArray?) -> Unit) {
			val plugin = AssSubtitlesPlugin(renderer)
			val effect = AssVideoEffect(Long.MAX_VALUE).also { it.attach(plugin) {} }
			val overlay = VideoAssOverlay(effect, { nanos }) { work.addLast(it) }
			try {
				overlay.configure(Size(PICTURES, 16))
				overlay.preview.playbackStarted(true)
				repeat(PICTURES) { index -> overlay.prepareFrame(index * STEP_US) }
				repeat(PICTURES) { index ->
					if (index % FRAMES_PER_DRAW == FRAMES_PER_DRAW - 1) work.removeFirstOrNull()?.run()
					val before = nanos
					val pixels = overlay.present(index * STEP_US) { it ?: intArrayOf() }
					videoWaitNanos = nanos - before
					inspect(index, pixels)
				}
			} finally {
				overlay.release()
				plugin.dispose()
			}
		}
	}
}
