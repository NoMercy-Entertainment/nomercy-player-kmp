// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.thumbnails

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.jetbrains.skia.Color
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface
import tv.nomercy.player.core.cues.SpriteCue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import androidx.compose.ui.graphics.Color as ComposeColor

// The desktop decoder, against bytes it actually has to decode.
//
// Every other test here hands the sprite a fake tile source, which is right for
// what those measure and useless for this: the one thing worth knowing about
// this class is whether it cuts the correct rectangle out of a real encoded
// image. So the sheet is built, encoded, and read back — a frame coming out the
// wrong colour means the crop is off by a frame.
class SkiaSpriteTileSourceTest {
	private val scope = CoroutineScope(Dispatchers.Unconfined)

	private val downloads = mutableListOf<String>()

	private suspend fun loadSheet(
		name: String,
		bytes: ByteArray? = twoTonedSheet(),
	): PreviewSprite? {
		val layout =
			"""
			WEBVTT

			00:00:00.000 --> 00:00:10.000
			$name.png#xywh=0,0,$FRAME_EDGE,$FRAME_EDGE

			00:00:10.000 --> 00:00:20.000
			$name.png#xywh=$FRAME_EDGE,0,$FRAME_EDGE,$FRAME_EDGE
			""".trimIndent()
		return loadPreviewSprite(
			"https://example.com/$name.png",
			"https://example.com/$name.vtt",
			SpriteFetchers(
				bytes = { url ->
					downloads += url
					bytes
				},
				text = { layout },
			),
			scope,
		)
	}

	// seek/preview-reuse
	@Test
	fun crossingATileBoundaryUsesOneDownload() =
		runTest {
			val sprite = assertNotNull(loadSheet("film"))
			try {
				assertEquals(ComposeColor.Red, sprite.frameAt(9.9)?.middlePixel())
				assertEquals(ComposeColor.Blue, sprite.frameAt(10.0)?.middlePixel())
				assertEquals(listOf("https://example.com/film.png"), downloads)
			} finally {
				sprite.release()
			}
		}

	// seek/preview-recovery
	@Test
	fun aMissingSheetDoesNotPreventTheNextSourceFromShowingPixels() =
		runTest {
			assertNull(loadSheet("broken", null))
			val sprite = assertNotNull(loadSheet("replacement"))
			try {
				assertEquals(ComposeColor.Blue, sprite.frameAt(15.0)?.middlePixel())
			} finally {
				sprite.release()
			}
		}

	// seek/preview-origin
	@Test
	fun theFirstTileOfTheNextSheetStartsAtItsOwnOrigin() =
		runTest {
			val first = assertNotNull(loadSheet("first"))
			try {
				assertEquals(ComposeColor.Blue, first.frameAt(19.9)?.middlePixel())
			} finally {
				first.release()
			}
			val second = assertNotNull(loadSheet("second", twoTonedSheet(left = GREEN)))
			try {
				val frame = assertNotNull(second.frameAt(0.0))
				assertEquals(FRAME_EDGE, frame.width)
				assertEquals(FRAME_EDGE, frame.height)
				assertEquals(ComposeColor.Green, frame.middlePixel())
			} finally {
				second.release()
			}
		}

	// picture/keyframe-preview
	@Test
	fun eachPreviewKeepsItsPixelsForTheWholeListedInterval() {
		val cues =
			listOf(
				FRAMES.first().copy(end = 1.25),
				FRAMES.last().copy(start = 1.25, end = 5.0),
				FRAMES.first().copy(start = 5.0, end = 6.0),
			)
		val tiles = assertNotNull(spriteTileSource(twoTonedSheet(), cues, scope))
		val preview = PreviewSprite(cues, tiles)
		try {
			val times = listOf(0.0, 1.249, 1.25, 3.0, 4.999, 5.0, 5.999)
			val red = ComposeColor.Red
			val blue = ComposeColor.Blue
			val pixels = times.map { seconds -> assertNotNull(preview.frameAt(seconds)).middlePixel() }
			assertEquals(listOf(red, red, blue, blue, blue, red, red), pixels)
		} finally {
			preview.release()
		}
	}

	@Test
	fun eachFrameComesBackWithItsOwnRegionOfTheSheet() {
		val source: SpriteTileSource? = spriteTileSource(twoTonedSheet(), FRAMES, scope)
		assertNotNull(source)

		val left: ImageBitmap? = source.frame(0)
		val right: ImageBitmap? = source.frame(1)

		assertNotNull(left)
		assertNotNull(right)
		assertEquals(ComposeColor.Red, left.middlePixel())
		assertEquals(ComposeColor.Blue, right.middlePixel())
	}

	@Test
	fun aFrameComesBackTheSizeItWasDeclared() {
		val source: SpriteTileSource? = spriteTileSource(twoTonedSheet(), FRAMES, scope)

		val frame: ImageBitmap? = source?.frame(0)

		assertEquals(FRAME_EDGE, frame?.width)
		assertEquals(FRAME_EDGE, frame?.height)
	}

	@Test
	fun bytesThatAreNotAnImageOpenNothing() {
		// An HTML error page served with a 200, which is what a reverse proxy in
		// front of a self-hosted server hands back when it is misconfigured.
		assertNull(spriteTileSource("<html>not a sheet</html>".encodeToByteArray(), FRAMES, scope))
	}

	@Test
	fun aFrameOffTheEdgeOfTheSheetIsDeclinedRatherThanRead() {
		// A VTT and a sheet that disagree, which happens when one is regenerated
		// and the other is still cached. Reading past the edge is a crash in the
		// native layer rather than a Kotlin exception.
		val past =
			listOf(
				SpriteCue(start = 0.0, end = 10.0, url = SHEET_URL, x = 9_000, y = 0, width = 320, height = 178),
			)

		assertNull(spriteTileSource(twoTonedSheet(), past, scope)?.frame(0))
	}

	@Test
	fun aReleasedSourceStopsAnsweringRatherThanReadingAClosedImage() {
		// A player torn down mid-scrub. The chrome's last draw pass can still be
		// in flight, and reading through a closed Skia image is a native crash.
		val source: SpriteTileSource? = spriteTileSource(twoTonedSheet(), FRAMES, scope)
		assertNotNull(source)
		source.frame(0)

		source.release()

		assertNull(source.frame(0))
	}
}

private fun ImageBitmap.middlePixel(): ComposeColor = toPixelMap()[width / 2, height / 2]

// Two frames side by side, one red and one blue, encoded as a real PNG.
private fun twoTonedSheet(left: Int = RED): ByteArray {
	val surface: Surface = Surface.makeRasterN32Premul(FRAME_EDGE * 2, FRAME_EDGE)

	surface.canvas.drawRect(
		Rect.makeXYWH(0f, 0f, FRAME_EDGE.toFloat(), FRAME_EDGE.toFloat()),
		Paint().apply { color = left },
	)
	surface.canvas.drawRect(
		Rect.makeXYWH(FRAME_EDGE.toFloat(), 0f, FRAME_EDGE.toFloat(), FRAME_EDGE.toFloat()),
		Paint().apply { color = BLUE },
	)

	return surface
		.makeImageSnapshot()
		.encodeToData(EncodedImageFormat.PNG)
		?.bytes
		?: error("the test sheet did not encode, so nothing below measures anything")
}

private const val SHEET_URL = "s.png"
private const val FRAME_EDGE = 32
private val RED: Int = Color.makeRGB(255, 0, 0)
private val GREEN: Int = Color.makeRGB(0, 255, 0)
private val BLUE: Int = Color.makeRGB(0, 0, 255)

private val FRAMES =
	listOf(
		SpriteCue(
			start = 0.0,
			end = 10.0,
			url = SHEET_URL,
			x = 0,
			y = 0,
			width = FRAME_EDGE,
			height = FRAME_EDGE,
		),
		SpriteCue(
			start = 10.0,
			end = 20.0,
			url = SHEET_URL,
			x = FRAME_EDGE,
			y = 0,
			width = FRAME_EDGE,
			height = FRAME_EDGE,
		),
	)
