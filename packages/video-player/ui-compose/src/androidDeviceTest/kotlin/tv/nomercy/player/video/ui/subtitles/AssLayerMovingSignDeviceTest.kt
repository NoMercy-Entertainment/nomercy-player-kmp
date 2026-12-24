// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.subtitles

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import tv.nomercy.player.video.ass.AssDeviceScripts
import tv.nomercy.player.video.subtitles.AssFrame
import tv.nomercy.player.video.subtitles.AssRenderer
import java.util.concurrent.CopyOnWriteArrayList

private const val SCRIPT_WIDTH = 320
private const val SCRIPT_HEIGHT = 180
private const val SCRIPT_SHAPE = SCRIPT_WIDTH / SCRIPT_HEIGHT.toFloat()
private const val SIGN_ROW = 40
private const val LEFT_X = 20
private const val MIDDLE_X = 120
private const val PAST_MIDDLE_X = 203
private const val GREEN_X = 270
private const val OVERLOAD_RENDER_NS = 60_000_000L
private const val REPLACEMENT_MS = 1417L
private const val LAST_SIGN_MS = 1708L
private const val EARLY_CUT_MS = 1458L
private const val EARLY_CUT_SECONDS = 1.458
private const val CUT_SECONDS = 1.50
private const val CLEAR_SECONDS = 1.75
private const val MOVED_SECONDS = 1.25
private const val REPLACEMENT_SECONDS = 1.417
private const val LAST_SIGN_SECONDS = 1.708
private const val FIRST_SIGN_MS = 1000L
private const val MOVED_MS = 1250L
private const val CUT_MS = 1500L
private const val CLEAR_MS = 1750L

class AssLayerMovingSignDeviceTest {
	@get:Rule
	val compose = createComposeRule()

	private val published = CopyOnWriteArrayList<Long>()
	private var clockNs = 0L
	private val decoder =
		DecoderFrames(subtitleDisplayLead(InstrumentationRegistry.getInstrumentation().targetContext)) { clockNs }

	@Test
	fun aMovingSignGivesWayToTheNextCueAndThenClearsWithoutAnotherTick() {
		checkSign(renderNs = 0L, expected = listOf(FIRST_SIGN_MS, MOVED_MS, CUT_MS, CLEAR_MS))
	}

	@Test
	fun anOverloadedRendererPaintsBetweenExpensiveFramesAndStillClears() {
		// The green sign holds unchanged from 1500 through 1708, then clears at 1750.
		val expected = listOf(FIRST_SIGN_MS, MOVED_MS, REPLACEMENT_MS, CUT_MS, CLEAR_MS)
		checkSign(renderNs = OVERLOAD_RENDER_NS, expected = expected)
	}

	private fun checkSign(
		renderNs: Long,
		expected: List<Long>,
	) {
		val native = deviceRenderer()
		val renderer = slowRenderer(native, renderNs)
		val frames = recordingFrames()
		val visible = mutableStateOf(true)
		try {
			renderer.loadTrack(AssDeviceScripts.MOTION)
			compose.setContent {
				if (visible.value) {
					// The layer fits the script's shape, so the measured box has that shape on any screen.
					Box(Modifier.aspectRatio(SCRIPT_SHAPE).background(Color.Black).testTag(SCREEN_TAG)) {
						AssSubtitleLayer(renderer, { 0L }, Modifier.fillMaxSize(), frames = frames)
					}
				}
			}
			playSign()
			assertEquals(expected, published.toList())
		} finally {
			decoder.retire()
			compose.runOnIdle { visible.value = false }
			compose.waitForIdle()
			native.release()
		}
	}

	private fun playSign() {
		decoder.announce(1.0, 0)
		checkAt(timeMs = 1000, redX = LEFT_X)
		decoder.announce(MOVED_SECONDS, 0)
		checkAt(timeMs = 1250, redX = MIDDLE_X)
		decoder.announce(REPLACEMENT_SECONDS, 0)
		checkAt(timeMs = 1500, green = true)
		decoder.announce(LAST_SIGN_SECONDS, 0)
		checkAt(timeMs = 1750)
	}

	// The next read starts after the preceding draw was acknowledged.
	private fun recordingFrames(): AssFrameCatchUp =
		object : AssFrameCatchUp by decoder {
			private var releasing: Long? = null

			override suspend fun awaitRelease(tick: AssFrameTick) {
				decoder.awaitRelease(tick)
				releasing = tick.timeMs
			}

			override suspend fun next(): AssFrameTick {
				releasing?.let { published.add(it) }
				releasing = null
				return decoder.next()
			}
		}

	private fun slowRenderer(
		native: AssRenderer,
		renderNs: Long,
	): AssRenderer =
		object : AssRenderer by native {
			override fun render(timeMillis: Long): AssFrame? {
				val picture = native.render(timeMillis)
				clockNs += renderNs
				announceWhileRendering(timeMillis, overloaded = renderNs > 0)
				return picture
			}
		}

	private fun announceWhileRendering(
		timeMillis: Long,
		overloaded: Boolean,
	) {
		// Force the cut to arrive while the sign is still being prepared.
		if (timeMillis == REPLACEMENT_MS) decoder.announce(EARLY_CUT_SECONDS, 0)
		// Under load both announcements are waiting by the end of one render.
		// With a fast renderer the second arrives during the first replacement.
		val cutAt = if (overloaded) REPLACEMENT_MS else EARLY_CUT_MS
		if (timeMillis == cutAt) decoder.announce(CUT_SECONDS, 0)
		if (timeMillis == LAST_SIGN_MS) decoder.announce(CLEAR_SECONDS, 0)
	}

	private fun checkAt(
		timeMs: Long,
		redX: Int? = null,
		green: Boolean = false,
	) {
		compose.waitUntil(PIXEL_TIMEOUT_MS) { timeMs in published }
		val pixels = compose.screenPixels()
		for (x in listOf(LEFT_X, MIDDLE_X, PAST_MIDDLE_X, GREEN_X)) {
			val expected =
				when {
					x == redX -> Color.Red
					x == GREEN_X && green -> Color.Green
					else -> Color.Black
				}
			val actual = pixels[x * pixels.width / SCRIPT_WIDTH, SIGN_ROW * pixels.height / SCRIPT_HEIGHT]
			assertEquals("time $timeMs at x=$x", expected.toArgb(), actual.toArgb())
		}
	}
}
