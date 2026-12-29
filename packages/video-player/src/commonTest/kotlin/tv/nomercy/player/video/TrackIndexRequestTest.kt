// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video

import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.ports.QualityLevel
import tv.nomercy.player.testing.FakeVideoBackend
import kotlin.test.Test
import kotlin.test.assertEquals

class TrackIndexRequestTest {
	@Test
	fun aQualityPickedByPositionIsAskedOnceWithThatPosition() =
		runTest {
			val backend =
				FakeVideoBackend().apply {
					levels = listOf(QualityLevel(1080, 6_000_000, "avc1"), QualityLevel(720, 3_000_000, "avc1"))
				}
			val player = NMVideoPlayer(backend = backend, video = backend)
			val asked = mutableListOf<QualityRequest>()
			player.on(VideoEvents.QualityRequested) { asked += it }

			player.quality(1)
			player.quality(9)

			assertEquals(listOf(QualityRequest(1), QualityRequest(9)), asked)
		}
}
