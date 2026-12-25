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
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import tv.nomercy.libass.AssFrame
import tv.nomercy.libass.AssRenderer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

private const val STEP_US = 42_000L
private const val SIGN_US = STEP_US * 2
private const val SIGN_MS = SIGN_US / 1000
private const val LONGEST_DRAW_SECONDS = 3L

// A sign of 754 lines took a TV about half a second, on the worker, while the video played.
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SubtitleStillBeingDrawnTest {
	private val signStarted = CountDownLatch(1)
	private val signMayFinish = CountDownLatch(1)
	private val worker = Executors.newSingleThreadExecutor()

	private val renderer =
		object : AssRenderer by RecordingRenderer() {
			override fun render(timeMillis: Long): AssFrame {
				if (timeMillis == SIGN_MS) {
					signStarted.countDown()
					signMayFinish.await(LONGEST_DRAW_SECONDS, TimeUnit.SECONDS)
				}
				return AssFrame(emptyList(), changed = true)
			}
		}
	private val source = AssVideoEffect(Long.MAX_VALUE).also { it.attach(AssSubtitlesPlugin(renderer)) {} }
	private val overlay = VideoAssOverlay(source, System::nanoTime, worker)

	@After
	fun stop() {
		signMayFinish.countDown()
		worker.shutdown()
		worker.awaitTermination(LONGEST_DRAW_SECONDS, TimeUnit.SECONDS)
	}

	private fun playUntilTheSignIsBeingDrawn() {
		overlay.configure(Size(320, 180))
		overlay.preview.playbackStarted(true)
		(0L..5L).forEach { overlay.prepareFrame(it * STEP_US) }
		overlay.present(0L) { true }
		overlay.present(STEP_US) { true }
		assertTrue(signStarted.await(LONGEST_DRAW_SECONDS, TimeUnit.SECONDS))
	}

	@Test
	fun theVideoMovesOnWhileTheWorkerDrawsTheFirstHeavySign() {
		playUntilTheSignIsBeingDrawn()
		assertNull("The video waited until the sign was drawn", overlay.present(SIGN_US) { true })
		assertTrue(overlay.pace.late)
	}

	@Test
	fun theSignShowsOnALaterPictureOnceItIsDrawn() {
		playUntilTheSignIsBeingDrawn()
		overlay.present(SIGN_US) { true }
		signMayFinish.countDown()
		worker.submit {}.get(LONGEST_DRAW_SECONDS, TimeUnit.SECONDS)
		assertEquals(true, overlay.present(SIGN_US + STEP_US) { true })
	}
}
