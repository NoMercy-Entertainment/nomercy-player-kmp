// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video

import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.ports.SubtitleTrack
import tv.nomercy.player.testing.FakeVideoBackend
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class WebShapedVideoCallsTest {
	@Test
	fun factoryCreatesTheEngineUsedByThePlayer() =
		runTest {
			val engine = FakeVideoBackend()
			val player = NMVideoPlayer(backendFactory = { engine })
			assertSame(engine, player.backend())
			player.dispose()
		}

	private class WindowBackend : FakeVideoBackend() {
		val asked: MutableList<Pair<Double, Double?>> = mutableListOf()

		override fun prefetchAt(seconds: Double) {
			asked += seconds to null
		}

		override fun prefetchAt(
			seconds: Double,
			windowSeconds: Double,
		) {
			asked += seconds to windowSeconds
		}
	}

	@Test
	fun thePrefetchWindowReachesTheBackend() =
		runTest {
			val backend = WindowBackend()
			val player = NMVideoPlayer(backend, backend, scope = backgroundScope)
			player.setup()

			player.prefetchAt(120.0)
			player.prefetchAt(240.0, windowSeconds = 30.0)

			assertEquals(listOf(120.0 to null, 240.0 to 30.0), backend.asked)
		}

	@Test
	fun addingASubtitleTrackAnswersIt() =
		runTest {
			val player = NMVideoPlayer(FakeVideoBackend(), scope = backgroundScope)
			player.setup()
			player.queue(listOf(VideoItem("ep-1")))
			val track = SubtitleTrack(id = "sub-nl", language = "nl", label = "Nederlands")

			assertEquals(track, player.addSubtitleTrack(track))
		}

	@Test
	fun setupKeepsTheVideoPlayerInTheChain() =
		runTest {
			val player = NMVideoPlayer(FakeVideoBackend(), scope = backgroundScope)

			val chained: NMVideoPlayer = player.setup()

			assertSame(player, chained)
		}
}
