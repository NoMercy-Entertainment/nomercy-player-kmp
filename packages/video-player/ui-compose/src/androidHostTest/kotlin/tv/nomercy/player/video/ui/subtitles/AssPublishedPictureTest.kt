// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.subtitles

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import tv.nomercy.player.video.subtitles.AssFrame
import tv.nomercy.player.video.subtitles.AssFrameCompositor
import tv.nomercy.player.video.subtitles.AssImage
import tv.nomercy.player.video.subtitles.AssRenderer
import tv.nomercy.player.video.subtitles.AssSize
import java.util.Collections
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// The producer rendered up to thirty-two pictures ahead into two reused bitmaps, so a
// picture waiting for its release was drawn over by a newer one and the screen showed
// the pixels of a later frame than its own.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [SDK_UNDER_TEST])
class AssPublishedPictureTest {
	@Test
	fun aPictureShownAtItsReleaseHoldsItsOwnFramesPixels() =
		runBlocking(Dispatchers.Default) {
			val source = AnnouncedAllAtOnce()
			val seen: MutableList<Int> = Collections.synchronizedList(mutableListOf())
			val drawing = AssDrawing(AssFrameCompositor(), AssPictureSurface())
			val feed = AssFeed({ 0L }, source) { 1.0 }

			val job =
				launch {
					MarkerRenderer().drive(drawing, IntSize(WIDTH, HEIGHT), feed) { picture ->
						seen += litColumn(picture) - source.shownTick()
					}
				}
			source.start(this)
			withTimeoutOrNull(RUN_MS) { source.allShown.receive() }
			job.cancel()

			val wrong: List<Int> = seen.filter { it != 0 }
			assertTrue(seen.size >= TICKS / 2, "only ${seen.size} of $TICKS pictures were shown")
			assertEquals(0, wrong.size, "pictures showing another frame's pixels: ${wrong.size} of ${seen.size}")
		}
}

private fun litColumn(picture: ImageBitmap): Int {
	val bitmap = picture.asAndroidBitmap()
	return (0 until bitmap.width).firstOrNull { bitmap.getPixel(it, 0) != 0 } ?: -1
}

// One lit pixel whose column is the frame's index: a picture is the frame it shows by
// where that pixel is.
private class MarkerRenderer : AssRenderer {
	override fun addFont(
		name: String,
		data: ByteArray,
	): Unit = Unit

	override fun clearFonts(): Unit = Unit

	override fun loadTrack(assContent: String): Unit = Unit

	override fun storageSize(): AssSize? = null

	override fun storageSize(
		width: Int,
		height: Int,
	): Unit = Unit

	override fun frameSize(
		width: Int,
		height: Int,
	): Unit = Unit

	override fun render(timeMillis: Long): AssFrame {
		val marker = AssImage((timeMillis - START_MS).toInt(), 0, 1, 1, 1, OPAQUE_WHITE, byteArrayOf(FULL))
		return AssFrame(images = listOf(marker), changed = true)
	}

	override fun release(): Unit = Unit
}

// Every frame announced at once, released one per interval: the producer is free to run
// as far ahead as the pipeline lets it.
private class AnnouncedAllAtOnce : AssFrameSource {
	val allShown = Channel<Unit>(1)
	private val ticks = Channel<AssFrameTick>(Channel.UNLIMITED)

	@Volatile
	private var released: Long = START_MS

	fun shownTick(): Int = (released - START_MS).toInt()

	fun start(scope: CoroutineScope) {
		val begin: Long = System.nanoTime() + FIRST_RELEASE_NS
		scope.launch { repeat(TICKS) { ticks.send(AssFrameTick(START_MS + it, begin + it * INTERVAL_NS)) } }
	}

	override suspend fun next(): AssFrameTick = ticks.receive()

	override suspend fun awaitRelease(tick: AssFrameTick) {
		val wait: Long = tick.releaseNs - System.nanoTime()
		if (wait > 0) delay(wait / NS_PER_MS)
		released = tick.timeMs
		if (tick.timeMs == START_MS + TICKS - 1) allShown.trySend(Unit)
	}
}

private const val SDK_UNDER_TEST = 34
private const val WIDTH = 64
private const val HEIGHT = 4
private const val TICKS = 40
private const val START_MS = 1_000L
private const val INTERVAL_NS = 25_000_000L
private const val FIRST_RELEASE_NS = 300_000_000L
private const val NS_PER_MS = 1_000_000L
private const val RUN_MS = 6_000L
private const val OPAQUE_WHITE = 0xFFFFFF00.toInt()
private const val FULL: Byte = -1
