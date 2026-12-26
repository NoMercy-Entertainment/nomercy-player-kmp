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
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import tv.nomercy.libass.AssFrame
import tv.nomercy.libass.AssRenderer

private const val STEP_US = 42_000L
private const val PICTURES = 24
private const val WORKER_EVERY = 6
private const val FAST_DRAW_NANOS = 5_000_000L
private const val SLOW_DRAW_NANOS = 500_000_000L

// The worker is already past this one, so the pause has to draw it.
private const val PAUSED_PICTURE = 20

// An ending song with thousands of one-pixel strips took a TV about half a second per picture.
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SlowSubtitleDrawTest {
	private val work = ArrayDeque<Runnable>()
	private val drawnWhileVideoWaited = mutableListOf<Long>()
	private var videoWaits = false
	private var nanos = 0L
	private var drawNanos = SLOW_DRAW_NANOS
	private var redraws = 0

	private val renderer =
		object : AssRenderer by RecordingRenderer() {
			override fun render(timeMillis: Long): AssFrame {
				nanos += drawNanos
				if (videoWaits) drawnWhileVideoWaited.add(timeMillis)
				return AssFrame(emptyList(), changed = true)
			}

			override fun addFont(
				name: String,
				data: ByteArray,
			) = whileFontArrives()
		}
	private var whileFontArrives: () -> Unit = {}
	private val plugin = AssSubtitlesPlugin(renderer)
	private val source = AssVideoEffect(Long.MAX_VALUE).also { it.attach(plugin) { redraws++ } }
	private val overlay = VideoAssOverlay(source, { nanos }) { work.addLast(it) }

	private fun show(us: Long): Boolean {
		videoWaits = true
		val changed = overlay.present(us) { true } ?: false
		videoWaits = false
		return changed
	}

	// Returns the indexes of the pictures that got new subtitles.
	private fun play(
		pictures: IntRange,
		shown: IntRange = pictures,
	): List<Int> {
		pictures.forEach { overlay.prepareFrame(it * STEP_US) }
		return shown.filter { index ->
			if (index % WORKER_EVERY == WORKER_EVERY - 1) work.removeFirstOrNull()?.run()
			show(index * STEP_US)
		}
	}

	private fun start() {
		overlay.configure(Size(320, 180))
		overlay.preview.playbackStarted(true)
	}

	private fun playFastAndThenDrawSlowly() {
		drawNanos = FAST_DRAW_NANOS
		start()
		play(0 until PICTURES)
		drawnWhileVideoWaited.clear()
		drawNanos = SLOW_DRAW_NANOS
	}

	@Test
	fun theVideoNeverWaitsForTheFirstDrawOfANewTrack() {
		playFastAndThenDrawSlowly()
		runBlocking { plugin.clear() }
		val changed = play(PICTURES until PICTURES * 2)
		assertEquals(emptyList<Long>(), drawnWhileVideoWaited)
		assertTrue("New subtitles only at $changed", changed.size >= 2)
		overlay.release()
	}

	@Test
	fun theVideoNeverWaitsForADrawWhileAFontArrives() {
		playFastAndThenDrawSlowly()
		whileFontArrives = { play(PICTURES until PICTURES * 2) }
		runBlocking { plugin.addFontLate("late.ttf", byteArrayOf(0)) }
		assertEquals(emptyList<Long>(), drawnWhileVideoWaited)
		overlay.release()
	}

	@Test
	fun everyPictureGetsItsOwnSubtitlesAgainAfterAQuickTrackChange() {
		playFastAndThenDrawSlowly()
		drawNanos = FAST_DRAW_NANOS
		runBlocking { plugin.clear() }
		play(PICTURES until PICTURES * 2)
		val changed = play(PICTURES * 2 until PICTURES * 3)
		assertEquals((PICTURES * 2 until PICTURES * 3).toList(), changed)
		overlay.release()
	}

	@Test
	fun aTrackChangeDrawsThePausedPictureAtOnce() {
		playFastAndThenDrawSlowly()
		overlay.preview.playbackStarted(false)
		runBlocking { plugin.clear() }
		val pausedUs = PICTURES * STEP_US
		show(pausedUs)
		assertEquals(listOf(pausedUs / 1000), drawnWhileVideoWaited)
		overlay.release()
	}

	@Test
	fun theVideoWaitsForOneSlowDrawAndThenKeepsMoving() {
		start()
		val changed = play(0 until PICTURES)
		assertEquals(listOf(0L), drawnWhileVideoWaited)
		assertTrue("New subtitles only at $changed", changed.size >= 3)
		overlay.release()
	}

	@Test
	fun aPauseDrawsTheSubtitlesOfThePausedPicture() {
		start()
		play(0 until PICTURES, shown = 0..PAUSED_PICTURE)
		overlay.preview.playbackStarted(false)
		assertEquals(1, redraws)
		val pausedUs = PAUSED_PICTURE * STEP_US
		show(pausedUs)
		assertEquals(listOf(0L, pausedUs / 1000), drawnWhileVideoWaited)
		overlay.release()
	}

	@Test
	fun aSeekDrawsTheSubtitlesOfItsOwnPicture() {
		start()
		play(0 until PICTURES)
		overlay.preview.resetSamples()
		show(90_000_000L)
		assertEquals(listOf(0L, 90_000L), drawnWhileVideoWaited)
		overlay.release()
	}

	@Test
	fun everyPictureGetsItsOwnSubtitlesAgainOnceDrawingIsFast() {
		start()
		play(0 until PICTURES)
		drawNanos = FAST_DRAW_NANOS
		play(PICTURES until PICTURES * 2)
		val changed = play(PICTURES * 2 until PICTURES * 3)
		assertEquals((PICTURES * 2 until PICTURES * 3).toList(), changed)
		overlay.release()
	}
}
