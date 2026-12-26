// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class SwapPictureWatchTest {
	private var restarts = 0
	private var canShow = true

	private fun TestScope.watch() = SwapPictureWatch(backgroundScope, canShow = { canShow }, restart = { restarts++ })

	private fun TestScope.passTimeout() {
		advanceTimeBy(SwapPictureWatch.TIMEOUT_MS)
		runCurrent()
	}

	@Test
	fun aSwapWithoutAPictureRestartsTheSourceOnce() =
		runTest {
			watch().swapped()
			advanceTimeBy(SwapPictureWatch.TIMEOUT_MS - 1)
			runCurrent()
			assertEquals(0, restarts)

			passTimeout()
			passTimeout()
			assertEquals(1, restarts)
		}

	@Test
	fun aPictureInTimeKeepsThePreparedEngine() =
		runTest {
			val watch = watch()
			watch.swapped()
			watch.settle()
			passTimeout()
			assertEquals(0, restarts)
		}

	@Test
	fun aPlayerWithNowhereToDrawIsLeftAlone() =
		runTest {
			canShow = false
			watch().swapped()
			passTimeout()
			assertEquals(0, restarts)
		}

	@Test
	fun aSlowLoadGetsItsFullTimeOnceMediaIsThere() =
		runTest {
			canShow = false
			watch().swapped()
			passTimeout()
			canShow = true
			advanceTimeBy(SwapPictureWatch.TIMEOUT_MS - 1)
			runCurrent()
			assertEquals(0, restarts)

			passTimeout()
			assertEquals(1, restarts)
		}

	@Test
	fun aSwapThatNeverGetsMediaStopsWatching() =
		runTest {
			canShow = false
			watch().swapped()
			advanceTimeBy(SwapPictureWatch.GIVE_UP_MS)
			runCurrent()
			canShow = true
			passTimeout()
			assertEquals(0, restarts)
		}
}
