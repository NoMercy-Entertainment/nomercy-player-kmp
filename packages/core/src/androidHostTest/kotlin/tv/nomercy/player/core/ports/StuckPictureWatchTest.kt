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
class StuckPictureWatchTest {
	private var recoveries = 0
	private var stuck = true

	private fun TestScope.watch() = StuckPictureWatch(backgroundScope, isStuck = { stuck }, recover = { recoveries++ })

	private fun TestScope.pass(milliseconds: Long) {
		advanceTimeBy(milliseconds)
		runCurrent()
	}

	private fun TestScope.passTimeout() = pass(StuckPictureWatch.TIMEOUT_MS)

	@Test
	fun aStuckPictureIsRecoveredOnce() =
		runTest {
			watch().start()
			pass(StuckPictureWatch.TIMEOUT_MS - 1)
			assertEquals(0, recoveries)

			passTimeout()
			passTimeout()
			assertEquals(1, recoveries)
		}

	@Test
	fun aPictureInTimeEndsTheWatch() =
		runTest {
			val watch = watch()
			watch.start()
			watch.settle()
			passTimeout()
			assertEquals(0, recoveries)
		}

	@Test
	fun shortWaitsDoNotAddUp() =
		runTest {
			watch().start()
			repeat(3) {
				stuck = true
				pass(StuckPictureWatch.TIMEOUT_MS / 2)
				stuck = false
				pass(StuckPictureWatch.TIMEOUT_MS / 2)
			}
			assertEquals(0, recoveries)
		}

	@Test
	fun aPauseInAStallOnlyStartsTheCountAgain() =
		runTest {
			watch().start()
			pass(StuckPictureWatch.TIMEOUT_MS / 2)
			stuck = false
			passTimeout()
			stuck = true
			pass(StuckPictureWatch.TIMEOUT_MS - 1)
			assertEquals(0, recoveries)

			passTimeout()
			assertEquals(1, recoveries)
		}

	@Test
	fun aPictureThatNeverSticksEndsTheWatch() =
		runTest {
			stuck = false
			watch().start()
			pass(StuckPictureWatch.GIVE_UP_MS)
			stuck = true
			passTimeout()
			assertEquals(0, recoveries)
		}
}
