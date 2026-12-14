// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video

import kotlinx.coroutines.test.runTest
import tv.nomercy.player.testing.FakeVideoBackend
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

// Port of the player-level prefetchAt / prerollAt / isPrerolled of web 2.15.0
// (player-web 656af7f2): the player forwards a skip target to its backend.
class PrerollSurfaceTest {
    private class SeekAheadBackend : FakeVideoBackend() {
        val prefetched: MutableList<Double> = mutableListOf()
        val prerolled: MutableList<Double> = mutableListOf()

        override fun prefetchAt(seconds: Double) {
            prefetched += seconds
        }

        override fun prerollAt(seconds: Double) {
            prerolled += seconds
        }

        override fun isPrerolled(seconds: Double): Boolean = seconds in prerolled
    }

    @Test
    fun theSkipTargetReachesTheBackend() =
        runTest {
            val backend = SeekAheadBackend()
            val player = NMVideoPlayer(backend, backend, scope = backgroundScope)
            player.setup()

            player.prefetchAt(120.0)
            player.prerollAt(240.0)

            assertEquals(listOf(120.0), backend.prefetched)
            assertEquals(listOf(240.0), backend.prerolled)
            assertTrue(player.isPrerolled(240.0))
            assertFalse(player.isPrerolled(120.0))
        }

    @Test
    fun aBackendWithoutPrerollAnswersFalse() =
        runTest {
            val backend = FakeVideoBackend()
            val player = NMVideoPlayer(backend, backend, scope = backgroundScope)
            player.setup()

            player.prerollAt(240.0)

            assertFalse(player.isPrerolled(240.0))
        }
}
