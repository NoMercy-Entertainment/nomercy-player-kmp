// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlannedStartTest {
    @Test
    fun aStartInThePastBeginsAtOnce() =
        runTest {
            val start = PlannedStart()

            assertTrue(start.awaitStart(start.now() - 1.0))
        }

    @Test
    fun aPlannedStartWaitsUntilItsTime() =
        runTest {
            val start = PlannedStart()

            assertTrue(start.awaitStart(start.now() + 5.0))
        }

    @Test
    fun aDisposeWakesAWaitingStartWithoutAFade() =
        runTest {
            val start = PlannedStart()
            val reached = async { start.awaitStart(start.now() + 60.0) }
            runCurrent()

            start.cancel()

            assertFalse(reached.await())
        }
}
