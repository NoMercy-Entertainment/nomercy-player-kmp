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
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import tv.nomercy.libass.AssFrame
import tv.nomercy.libass.AssFrameCompositor
import tv.nomercy.libass.AssImage
import tv.nomercy.libass.AssRenderer
import tv.nomercy.libass.AssSize
import tv.nomercy.player.core.device.FormFactor
import tv.nomercy.player.core.errors.ErrorScope
import tv.nomercy.player.core.errors.Severity
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.ItemChange
import tv.nomercy.player.core.events.PlaySource
import tv.nomercy.player.core.events.PlayerErrorEvent
import tv.nomercy.player.core.events.SeekPosition
import tv.nomercy.player.core.events.TimeUpdate
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.video.NMVideoPlayer
import tv.nomercy.player.video.Stretching
import tv.nomercy.player.video.ui.chrome.ChromeSlots
import tv.nomercy.player.video.ui.chrome.RecordingVideoBackend
import tv.nomercy.player.video.ui.chrome.VideoChrome
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

// The ASS layer's regression cells with the real wiring: each mounts the layer, alone
// or through the chrome, and reads what it drew or what the renderer was asked.
@OptIn(ExperimentalTestApi::class)
class AssSubtitleMatrixTest {
	// Playing and Time arrive before the picture on a resume and must not open the gate.
	@Test
	fun gate01PlayingAndTimeDoNotComposeTheStyledSlotButFirstFrameDoes() =
		assertGate(composedAfter = true, "the ASS slot did not appear on FirstFrame") { player, composed ->
			player.emit(CoreEvents.Playing, Unit)
			player.emit(CoreEvents.Time, TimeUpdate(time = 600.0, duration = 1400.0, percentage = 42.0))
			waitForIdle()
			assertFalse(composed(), "the ASS slot was composed on Playing/Time, before any picture")
			player.emit(CoreEvents.FirstFrame, Unit)
		}

	// A new item takes the gate down; the old picture must not show before the next FirstFrame.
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

			player.emit(CoreEvents.FirstFrame, Unit)
			awaitAlpha(1f)
			player.emit(CoreEvents.Item, ItemChange(item = null, index = 1))
			awaitAlpha(0f)
			player.emit(CoreEvents.FirstFrame, Unit)
			awaitAlpha(1f)
			mounted = false
			waitForIdle()
		}

	@Test
	fun gate03PauseAndSeekedBeforeFirstFrameDoNotComposeTheSlot() =
		assertGate(composedAfter = false, "the ASS slot was composed on Pause/Seeked, before any picture") { player, _ ->
			player.emit(CoreEvents.Pause, PlaySource())
			player.emit(CoreEvents.Seeked, SeekPosition(time = 12.0))
		}

	@Test
	fun gate04ErrorThenFirstFrameStillComposesTheSlot() =
		assertGate(composedAfter = true, "the ASS slot did not appear on FirstFrame after an Error") { player, _ ->
			player.emit(CoreEvents.Error, PlayerErrorEvent("e", "m", Severity.WARNING, ErrorScope.core()))
			player.emit(CoreEvents.FirstFrame, Unit)
		}

	@Test
	fun gate05FirstFrameThenEndedKeepsTheSlotComposed() =
		assertGate(composedAfter = true, "Ended closed the gate that FirstFrame opened") { player, _ ->
			player.emit(CoreEvents.FirstFrame, Unit)
			player.emit(CoreEvents.Ended, Unit)
		}

	// The item the loop watches changing blanks the picture.
	@Test
	fun gate06ANewItemKeyPublishesABlankPicture() =
		runBlocking(Dispatchers.Default) {
			val key = AtomicReference<Any?>("first")
			val published: MutableList<AssOverlay> = Collections.synchronizedList(mutableListOf())
			val drawing = AssDrawing(AssFrameCompositor(), AssPictureSurface())
			val feed = AssFeed({ 0L }, SilentSource, { key.get() })

			val job = launch { MatrixRenderer().drive(drawing, IntSize(WIDTH, HEIGHT), feed) { published += it } }
			try {
				withTimeout(TIMEOUT_MS) { while (published.isEmpty()) delay(POLL_MS) }
				assertEquals(1f, published[0].centerAlpha(), "the first picture was not drawn")

				key.set("second")
				withTimeout(TIMEOUT_MS) { while (published.size < 2) delay(POLL_MS) }
				assertEquals(0f, published[1].centerAlpha(), "the old item's picture stayed on screen")
			} finally {
				job.cancelAndJoin()
			}
		}

	// A resize starts a second loop while the first is inside a frame; render and
	// frameSize must never run at the same time on the renderer.
	@Test
	fun resize01ARenderAndASizingNeverOverlapWhenTheLoopRestarts() = assertNoOverlap(resizes = 1)

	@Test
	fun resize02TwoResizesWhileARenderIsHeldNeverOverlap() = assertNoOverlap(resizes = 2)

	// The layer leaving while a render is held lets it finish and never sizes after.
	@Test
	fun resize03DisposeDuringAHeldRenderNeverSizesAfterward() =
		runComposeUiTest {
			val renderer = MatrixRenderer()
			var mounted: Boolean by mutableStateOf(true)

			setContent {
				if (mounted) {
					Box(modifier = Modifier.width(WIDTH.dp).height(HEIGHT.dp)) {
						AssSubtitleLayer(renderer = renderer, positionMs = { 0L })
					}
				}
			}
			awaitAlpha(1f)

			renderer.holdNextRender = true
			waitUntil(timeoutMillis = TIMEOUT_MS) { renderer.holding }
			mounted = false
			waitForIdle()
			renderer.release.countDown()
			Thread.sleep(SETTLE_WALL_MS)
			val rendersAtRest: Int = renderer.renders

			Thread.sleep(SETTLE_WALL_MS)
			assertFalse(renderer.overlap, "frameSize or render ran inside the held render after the layer left")
			assertEquals(HEIGHT, renderer.height, "a sizing ran after the layer was disposed")
			assertEquals(rendersAtRest, renderer.renders, "the loop kept rendering after the layer left")
		}

	// Android paints the native size fitted, so the cues are fitted too.
	@Test
	fun stretch04NoneRastersTheFittedBox() = assertRaster(Stretching.None, AssSize(PANE_W, FIT_H), frames = null)

	@Test
	fun stretch05FillRastersThePaneOnTheFrameAnnouncedPath() =
		assertRaster(Stretching.Fill, AssSize(PANE_W, PANE_H), frames = SilentSource)

	// A mode picked while the layer is mounted re-sizes the raster on the frame-announced path.
	@Test
	fun stretch07ChangingTheModeAtRuntimeResizesTheRasterOnTheFrameAnnouncedPath() =
		runComposeUiTest {
			val renderer = MatrixRenderer(space = AssSize(SCRIPT_W, SCRIPT_H))
			var mode: Stretching by mutableStateOf(Stretching.Uniform)
			var mounted: Boolean by mutableStateOf(true)

			setContent {
				if (mounted) {
					Box(modifier = Modifier.width(PANE_W.dp).height(PANE_H.dp)) {
						AssSubtitleLayer(renderer, positionMs = { 0L }, frames = SilentSource, stretching = mode)
					}
				}
			}

			waitUntil(timeoutMillis = TIMEOUT_MS) { renderer.width == PANE_W && renderer.height == FIT_H }
			mode = Stretching.Fill
			waitUntil(timeoutMillis = TIMEOUT_MS) { renderer.width == PANE_W && renderer.height == PANE_H }
			mounted = false
			waitForIdle()
		}

	private fun ComposeUiTest.awaitAlpha(alpha: Float) {
		waitUntil(timeoutMillis = TIMEOUT_MS) {
			onNodeWithTag(ASS_SUBTITLE_TAG).captureToImage().toPixelMap()[CENTER_X, CENTER_Y].alpha == alpha
		}
	}

	private fun AssOverlay.centerAlpha(): Float = requireNotNull(bitmap).toPixelMap()[CENTER_X, CENTER_Y].alpha

	private fun assertNoOverlap(resizes: Int) =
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
			awaitAlpha(1f)

			renderer.holdNextRender = true
			waitUntil(timeoutMillis = TIMEOUT_MS) { renderer.holding }
			repeat(resizes) {
				height -= RESIZE
				repeat(SETTLE_FRAMES) { mainClock.advanceTimeByFrame() }
			}
			// Wall time, because the loops run off the test clock.
			Thread.sleep(SETTLE_WALL_MS)
			val overlapped: Boolean = renderer.overlap
			renderer.release.countDown()

			waitUntil(timeoutMillis = TIMEOUT_MS) { renderer.height == HEIGHT - resizes * RESIZE }
			assertFalse(overlapped, "frameSize ran while the held render was still inside the renderer")
			assertFalse(renderer.overlap, "render and frameSize overlapped after the release")
			mounted = false
			waitForIdle()
		}

	private fun assertGate(
		composedAfter: Boolean,
		message: String,
		script: ComposeUiTest.(NMVideoPlayer, () -> Boolean) -> Unit,
	) = runComposeUiTest {
		val player = NMVideoPlayer(RecordingVideoBackend())
		var composed: Boolean by mutableStateOf(false)
		var mounted: Boolean by mutableStateOf(true)
		val slots =
			ChromeSlots(
				styledSubtitles = { _, _ ->
					DisposableEffect(Unit) {
						composed = true
						onDispose { composed = false }
					}
				},
			)

		setContent {
			if (mounted) {
				LaunchedEffect(player) { player.setup(PlayerConfig()) }
				Box(modifier = Modifier.width(WIDTH.dp).height(HEIGHT.dp)) {
					VideoChrome(player, FormFactor.Desktop, slots = slots)
				}
			}
		}
		waitForIdle()

		script(player) { composed }
		waitForIdle()
		assertEquals(composedAfter, composed, message)
		mounted = false
		waitForIdle()
	}

	private fun assertRaster(
		stretching: Stretching,
		expected: AssSize,
		frames: AssFrameSource?,
	) = runComposeUiTest {
		val renderer = MatrixRenderer(space = AssSize(SCRIPT_W, SCRIPT_H))
		var mounted: Boolean by mutableStateOf(true)

		setContent {
			if (mounted) {
				Box(modifier = Modifier.width(PANE_W.dp).height(PANE_H.dp)) {
					AssSubtitleLayer(renderer, positionMs = { 0L }, frames = frames, stretching = stretching)
				}
			}
		}

		waitUntil(timeoutMillis = TIMEOUT_MS) { renderer.asked && renderer.width > 0 }
		mounted = false
		waitForIdle()

		assertEquals(expected, AssSize(renderer.width, renderer.height), "the cue box for $stretching")
	}
}

// A frame source that never announces: the loop runs on its own idle poll.
private object SilentSource : AssFrameSource {
	override suspend fun next(): AssFrameTick = awaitCancellation()

	override suspend fun awaitRelease(tick: AssFrameTick): Unit = Unit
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
	private val rendered = AtomicInteger()

	val renders: Int get() = rendered.get()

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
			rendered.incrementAndGet()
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
private const val POLL_MS = 20L

// A 640x360 script in an 800x600 pane: fitted 800x450, whole pane 800x600.
private const val SCRIPT_W = 640
private const val SCRIPT_H = 360
private const val PANE_W = 800
private const val PANE_H = 600
private const val FIT_H = 450
