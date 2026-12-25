// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ass

import android.util.Log
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import tv.nomercy.libass.AssImage
import tv.nomercy.libass.AssRenderer
import tv.nomercy.libass.AssRenderers
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class TelevisionTrackTest {
	@Test
	fun nativeAndroidParserLoadsTheFullTelevisionTrackOnce() =
		runBlocking<Unit> {
			val heap = Runtime.getRuntime().maxMemory()
			// A 113 MiB input alone cannot fit on a small-heap phone.
			assumeTrue(heap >= 160L * 1024 * 1024)
			val renderer = assertNotNull(newTestRenderer(), AssRenderers.whyUnavailable())
			withTelevisionTrack(renderer) { _, bytes ->
				assertTrue(renderer.hasTrack())
				renderer.frameSize(1920, 1080)
				renderer.assertMarker(999, null)
				renderer.assertMarker(1000, 124)
				renderer.assertMarker(1049, 124)
				renderer.assertMarker(1050, 1224)
				renderer.assertMarker(1_144_850, 1224) // Last drawing
				renderer.assertMarker(1000, 124)
				renderer.assertMarker(1_442_650, null) // End of track
				assertEquals(0L, renderer.droppedRenders())
				Log.i("TelevisionTrackTest", "heap=$heap bytes=${bytes.size} loaded=true checked=7")
			}
		}

	private fun AssRenderer.assertMarker(
		ms: Long,
		expectedX: Int?,
	) {
		val frame = assertNotNull(render(ms), "No native frame at $ms ms")
		if (expectedX == null) {
			assertTrue(frame.images.isEmpty(), "Unexpected pixels at $ms ms")
			return
		}
		for (x in listOf(124, 1224)) {
			assertEquals(x == expectedX, frame.images.any { it.covers(x, 124) }, "Marker x=$x at $ms ms")
		}
	}

	private fun AssImage.covers(
		column: Int,
		row: Int,
	): Boolean =
		column - x in 0 until width &&
			row - y in 0 until height &&
			pixels[(row - y) * stride + column - x].toInt() != 0
}
