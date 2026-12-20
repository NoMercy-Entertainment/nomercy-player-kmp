// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.subtitles

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import tv.nomercy.player.core.device.FormFactor
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.ItemChange
import tv.nomercy.player.core.events.TimeUpdate
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.video.NMVideoPlayer
import tv.nomercy.player.video.Stretching
import tv.nomercy.player.video.subtitles.AssFrame
import tv.nomercy.player.video.subtitles.AssImage
import tv.nomercy.player.video.subtitles.AssRenderer
import tv.nomercy.player.video.subtitles.AssSize
import tv.nomercy.player.video.ui.chrome.ChromeSlots
import tv.nomercy.player.video.ui.chrome.RecordingVideoBackend
import tv.nomercy.player.video.ui.chrome.VideoChrome
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Ignore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The ASS subtitle regression matrix, at the layer, with the real wiring.
 *
 * Cell ids are the test names; the matrix is
 * `regression-matrix/player-kmp-ass-subtitles/matrix.md`. Every cell here mounts
 * the composable (alone or through the chrome) and reads what it drew or what
 * the renderer was asked, because the earlier fixes for these bugs were graded
 * on a pure function and came back.
 */
@OptIn(ExperimentalTestApi::class)
class AssSubtitleMatrixTest {
	// GATE-01: Playing and Time arrive before the picture on a resume and must not
	// open the gate (154b0869, 42794fc1, f87329ee). Through the chrome, because the
	// chrome is what gates the slot.
	@Test
	fun gate01PlayingAndTimeDoNotComposeTheStyledSlotButFirstFrameDoes() =
		runComposeUiTest {
			val player = NMVideoPlayer(RecordingVideoBackend())
			var composed: Boolean by mutableStateOf(false)
			var mounted: Boolean by mutableStateOf(true)

			setContent {
				if (mounted) {
					LaunchedEffect(player) { player.setup(PlayerConfig()) }
					Box(modifier = Modifier.width(WIDTH.dp).height(HEIGHT.dp)) {
						VideoChrome(
							player,
							FormFactor.Desktop,
							slots =
								ChromeSlots(
									styledSubtitles = { _, _ ->
										DisposableEffect(Unit) {
											composed = true
											onDispose { composed = false }
										}
									},
								),
						)
					}
				}
			}
			waitForIdle()

			player.emit(CoreEvents.Playing, Unit)
			player.emit(CoreEvents.Time, TimeUpdate(time = 600.0, duration = 1400.0, percentage = 42.0))
			waitForIdle()
			assertFalse(composed, "the ASS slot was composed on Playing/Time, before any picture")

			player.emit(CoreEvents.FirstFrame, Unit)
			waitForIdle()
			assertTrue(composed, "the ASS slot did not appear on FirstFrame")
			mounted = false
			waitForIdle()
		}

	// GATE-02: a new item takes the gate down and the next FirstFrame brings it back
	// (6b640e37). The picture of the old item must not show in between.
	@Test
	fun gate02ItemChangeHidesThePictureUntilTheNextFirstFrame() =
		runComposeUiTest {
			val renderer = MatrixRenderer()
			val player = NMVideoPlayer(RecordingVideoBackend())
			var mounted: Boolean by mutableStateOf(true)

			setContent {
				if (mounted) {
					LaunchedEffect(player) { player.setup(PlayerConfig()) }
					Box(modifier = Modifier.width(WIDTH.dp).height(HEIGHT.dp)) {
						AssSubtitleLayer(renderer = renderer, positionMs = { 0L }, player = player)
					}
				}
			}
			waitForIdle()

			fun center() = onNodeWithTag(ASS_SUBTITLE_TAG).captureToImage().toPixelMap()[CENTER_X, CENTER_Y]

			player.emit(CoreEvents.FirstFrame, Unit)
			waitUntil(timeoutMillis = TIMEOUT_MS) { center().alpha == 1f }

			player.emit(CoreEvents.Item, ItemChange(item = null, index = 1))
			waitUntil(timeoutMillis = TIMEOUT_MS) { center().alpha == 0f }

			player.emit(CoreEvents.FirstFrame, Unit)
			waitUntil(timeoutMillis = TIMEOUT_MS) { center().alpha == 1f }
			mounted = false
			waitForIdle()
		}

	// RESIZE-01: a resize starts a second loop while the first is inside a frame.
	// Render and frameSize must never run at the same time on the renderer (c2442349).
	@Test
	fun resize01ARenderAndASizingNeverOverlapWhenTheLoopRestarts() =
		runComposeUiTest {
			val renderer = MatrixRenderer()
			var height: Int by mutableIntStateOf(HEIGHT)
			var mounted: Boolean by mutableStateOf(true)

			setContent {
				if (mounted) {
					Box(modifier = Modifier.width(WIDTH.dp).height(height.dp)) {
						AssSubtitleLayer(renderer = renderer, positionMs = { 0L })
					}
				}
			}

			fun center() = onNodeWithTag(ASS_SUBTITLE_TAG).captureToImage().toPixelMap()[CENTER_X, CENTER_Y]
			waitUntil(timeoutMillis = TIMEOUT_MS) { center().alpha == 1f }

			renderer.holdNextRender = true
			waitUntil(timeoutMillis = TIMEOUT_MS) { renderer.holding }
			height = HEIGHT - RESIZE
			repeat(SETTLE_FRAMES) { mainClock.advanceTimeByFrame() }
			// The new loop has had every chance to reach frameSize by now; wall time,
			// because the loops run off the test clock.
			Thread.sleep(SETTLE_WALL_MS)
			val overlapped: Boolean = renderer.overlap
			renderer.release.countDown()

			try {
				waitUntil(timeoutMillis = TIMEOUT_MS) { renderer.height == HEIGHT - RESIZE }
				assertFalse(overlapped, "frameSize ran while the previous loop was still inside render")
				assertFalse(renderer.overlap, "render and frameSize overlapped after the release")
			} finally {
				renderer.release.countDown()
				mounted = false
				waitForIdle()
			}
		}

	// STRETCH-01..04: the raster follows the painted picture for every Stretching mode
	// (fbef3371). Through the composable: the earlier test called rasterSize alone.
	@Test
	fun stretch01UniformRastersTheFittedBox() = assertRaster(Stretching.Uniform, AssSize(PANE_W, FIT_H))

	@Ignore("DEFECT on master: AssSubtitleLayer never passes `stretching` to rasterSize; Fill keeps the Uniform box")
	@Test
	fun stretch02FillRastersThePane() = assertRaster(Stretching.Fill, AssSize(PANE_W, PANE_H))

	@Ignore("DEFECT on master: AssSubtitleLayer never passes `stretching` to rasterSize; ExactFit keeps the Uniform box")
	@Test
	fun stretch03ExactFitRastersThePane() = assertRaster(Stretching.ExactFit, AssSize(PANE_W, PANE_H))

	@Ignore("DEFECT on master: AssSubtitleLayer never passes `stretching` to rasterSize; None keeps the Uniform box")
	@Test
	fun stretch04NoneRastersTheScriptsOwnBox() = assertRaster(Stretching.None, AssSize(SCRIPT_W, SCRIPT_H))

	private fun assertRaster(
		stretching: Stretching,
		expected: AssSize,
	) = runComposeUiTest {
		val renderer = MatrixRenderer(space = AssSize(SCRIPT_W, SCRIPT_H))
		var mounted: Boolean by mutableStateOf(true)

		setContent {
			if (mounted) {
				Box(modifier = Modifier.width(PANE_W.dp).height(PANE_H.dp)) {
					AssSubtitleLayer(renderer = renderer, positionMs = { 0L }, stretching = stretching)
				}
			}
		}

		waitUntil(timeoutMillis = TIMEOUT_MS) { renderer.asked && renderer.width > 0 }
		mounted = false
		waitForIdle()

		assertEquals(expected, AssSize(renderer.width, renderer.height), "the cue box for $stretching")
	}
}

// One white run, then "unchanged". It can hold a render until released, and it
// notices when two native calls are inside it at once.
private class MatrixRenderer(
	private var space: AssSize? = null,
) : AssRenderer {
	val release = CountDownLatch(1)
	private val inside = AtomicInteger()

	@Volatile var asked: Boolean = false
		private set

	@Volatile var width: Int = 0
		private set

	@Volatile var height: Int = 0
		private set

	@Volatile var overlap: Boolean = false
		private set

	@Volatile var holdNextRender: Boolean = false

	@Volatile var holding: Boolean = false
		private set

	private var drawn: Boolean = false

	private fun <T> exclusive(block: () -> T): T {
		if (inside.incrementAndGet() > 1) overlap = true
		try {
			return block()
		} finally {
			inside.decrementAndGet()
		}
	}

	override fun render(timeMillis: Long): AssFrame? =
		exclusive {
			asked = true
			if (holdNextRender) {
				holdNextRender = false
				holding = true
				release.await(HOLD_SECONDS, TimeUnit.SECONDS)
			}
			if (drawn) {
				null
			} else {
				drawn = true
				AssFrame(images = listOf(run()), changed = true)
			}
		}

	override fun frameSize(
		width: Int,
		height: Int,
	): Unit =
		exclusive {
			this.width = width
			this.height = height
		}

	override fun addFont(
		name: String,
		data: ByteArray,
	): Unit = Unit

	override fun clearFonts(): Unit = Unit

	override fun loadTrack(assContent: String): Unit = Unit

	override fun storageSize(): AssSize? = space

	override fun storageSize(
		width: Int,
		height: Int,
	) {
		space = AssSize(width, height)
	}

	override fun release(): Unit = Unit

	private fun run(): AssImage =
		// Positional: x, y, width, height, stride, the libass color, the coverage.
		AssImage(
			RUN_X,
			RUN_Y,
			RUN_WIDTH,
			RUN_HEIGHT,
			RUN_WIDTH,
			OPAQUE_WHITE,
			ByteArray(RUN_WIDTH * RUN_HEIGHT) { FULL_COVERAGE },
		)
}

private const val WIDTH = 640
private const val HEIGHT = 360
private const val RESIZE = 10
private const val RUN_X = 40
private const val RUN_Y = 40
private const val RUN_WIDTH = 80
private const val RUN_HEIGHT = 40
private const val CENTER_X = RUN_X + RUN_WIDTH / 2
private const val CENTER_Y = RUN_Y + RUN_HEIGHT / 2
private const val OPAQUE_WHITE = 0xFFFFFF00.toInt()
private const val FULL_COVERAGE = 0xFF.toByte()
private const val TIMEOUT_MS = 5_000L
private const val HOLD_SECONDS = 10L
private const val SETTLE_FRAMES = 5
private const val SETTLE_WALL_MS = 400L

// A 640x360 script in an 800x600 pane: fitted 800x450, whole pane 800x600, native 640x360.
private const val SCRIPT_W = 640
private const val SCRIPT_H = 360
private const val PANE_W = 800
private const val PANE_H = 600
private const val FIT_H = 450
