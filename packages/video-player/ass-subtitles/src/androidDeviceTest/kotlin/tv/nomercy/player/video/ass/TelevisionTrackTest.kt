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
import kotlin.test.Test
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
				Log.i("TelevisionTrackTest", "heap=$heap bytes=${bytes.size} loaded=true")
			}
		}
}
