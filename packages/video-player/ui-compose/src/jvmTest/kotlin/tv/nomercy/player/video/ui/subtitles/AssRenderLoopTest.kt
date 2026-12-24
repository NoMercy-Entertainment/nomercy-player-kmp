// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.subtitles

import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import tv.nomercy.player.video.subtitles.AssFrame
import tv.nomercy.player.video.subtitles.AssFrameCompositor
import tv.nomercy.player.video.subtitles.AssRenderer
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class AssRenderLoopTest {
	@Test
	fun anItemChangeIsReportedOnce() {
		var item = "first"
		val watch = ItemWatch { item }

		assertFalse(watch.changed())
		item = "second"
		assertTrue(watch.changed())
		assertFalse(watch.changed())
	}

	@Test
	fun aRepaintStaysOwedUntilAPictureIsDrawn() {
		assertTrue(repaintAfter(repaint = true, clear = false, drawn = null))
		assertFalse(repaintAfter(repaint = true, clear = false, drawn = "picture"))
		assertFalse(repaintAfter(repaint = false, clear = false, drawn = null))
		assertTrue(repaintAfter(repaint = false, clear = true, drawn = "blank"))
	}

	@Test
	fun aNewItemRendersForItsOwnPositionInsteadOfTheLastFrameOfTheOldItem() =
		runBlocking(Dispatchers.Default) {
			val renderer = BurstRenderer()
			val announced = Channel<AssFrameTick>(1)
			val item = AtomicInteger(1)
			val feed = AssFeed({ NEW_ITEM_MS }, ChannelFrames(announced), itemKey = item::get)
			val job = launch { renderer.drive(newDrawing(), SURFACE, feed) {} }
			try {
				awaitRendered(renderer, NEW_ITEM_MS)
				announced.send(AssFrameTick(OLD_ITEM_MS, 0L))
				awaitRendered(renderer, OLD_ITEM_MS)

				item.set(2)
				awaitRendered(renderer, NEW_ITEM_MS)
			} finally {
				job.cancelAndJoin()
			}
		}

	// A resize starts the next loop while the first is still drawing on the same buffers.
	@Test
	fun twoLoopsNeverUseOneDrawingAtTheSameTime() =
		runBlocking(Dispatchers.Default) {
			val renderer = OverlapRenderer()
			val drawing = newDrawing()
			val loops =
				List(2) {
					launch { renderer.drive(drawing, SURFACE, AssFeed({ 0L }, SteadyFrames())) {} }
				}
			try {
				assertNotNull(withTimeoutOrNull(WAIT_MS) { while (renderer.calls.get() < OVERLAP_CALLS) delay(POLL_MS) })
				assertEquals(1, renderer.mostAtOnce.get())
			} finally {
				loops.forEach { it.cancelAndJoin() }
			}
		}

	@Test
	fun pollingKeepsItsOwnPaceWhenTheDisplayClockDoesNotThrottle() =
		runBlocking(Dispatchers.Default) {
			val polls = AtomicInteger()
			val feed = AssFeed({ polls.incrementAndGet().toLong() }, frames = null)

			withTimeoutOrNull(POLLING_MS) {
				withContext(UnthrottledClock) { BurstRenderer().drive(newDrawing(), SURFACE, feed) {} }
			}

			assertTrue(polls.get() in 2..MOST_POLLS, "polled ${polls.get()} times in $POLLING_MS ms")
		}
}

private fun newDrawing() = AssDrawing(AssFrameCompositor(), AssPictureSurface())

private suspend fun awaitRendered(
	renderer: BurstRenderer,
	timeMs: Long,
) {
	val rendered = withTimeoutOrNull(WAIT_MS) { while (renderer.asked.lastOrNull() != timeMs) delay(POLL_MS) }
	assertNotNull(rendered, "no render for $timeMs, asked for ${renderer.asked.toList()}")
}

private class ChannelFrames(
	private val announced: Channel<AssFrameTick>,
) : AssFrameSource {
	override suspend fun next(): AssFrameTick = announced.receive()

	override suspend fun awaitRelease(tick: AssFrameTick): Unit = Unit
}

private class SteadyFrames : AssFrameSource {
	private var frame = 0L

	override suspend fun next(): AssFrameTick {
		delay(1)
		return AssFrameTick(frame++, 0L)
	}

	override suspend fun awaitRelease(tick: AssFrameTick): Unit = Unit
}

private class OverlapRenderer(
	renderer: AssRenderer = BurstRenderer(),
) : AssRenderer by renderer {
	val calls = AtomicInteger()
	val mostAtOnce = AtomicInteger()
	private val active = AtomicInteger()

	override fun render(timeMillis: Long): AssFrame {
		val now = active.incrementAndGet()
		mostAtOnce.accumulateAndGet(now, ::maxOf)
		// Rendering is a blocking native call, so this one blocks too.
		Thread.sleep(RENDER_MS)
		active.decrementAndGet()
		calls.incrementAndGet()
		return AssFrame(images = emptyList(), changed = true)
	}
}

private object UnthrottledClock : MonotonicFrameClock {
	override suspend fun <R> withFrameNanos(onFrame: (frameTimeNanos: Long) -> R): R = onFrame(System.nanoTime())
}

private val SURFACE = IntSize(320, 180)
private const val OLD_ITEM_MS = 200_000L
private const val NEW_ITEM_MS = 120_000L
private const val WAIT_MS = 5_000L
private const val POLL_MS = 5L
private const val RENDER_MS = 5L
private const val OVERLAP_CALLS = 40
private const val POLLING_MS = 800L

// 800 ms at a 16 ms floor is 50 polls.
private const val MOST_POLLS = 51
