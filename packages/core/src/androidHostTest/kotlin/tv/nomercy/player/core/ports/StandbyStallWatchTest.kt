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
class StandbyStallWatchTest {
	private var givenUp = 0

	private fun TestScope.watch() = StandbyStallWatch(backgroundScope, giveUp = { givenUp++ })

	private fun TestScope.pass(milliseconds: Long) {
		advanceTimeBy(milliseconds)
		runCurrent()
	}

	@Test
	fun aShortStallKeepsThePreparedSource() =
		runTest {
			val watch = watch()
			watch.stalled()
			pass(StandbyStallWatch.PATIENCE_MS - 1)
			watch.settle()
			pass(StandbyStallWatch.PATIENCE_MS)
			assertEquals(0, givenUp)
		}

	@Test
	fun aStallThatLastsGivesThePreparedSourceUpOnce() =
		runTest {
			watch().stalled()
			pass(StandbyStallWatch.PATIENCE_MS)
			pass(StandbyStallWatch.PATIENCE_MS)
			assertEquals(1, givenUp)
		}

	@Test
	fun twoShortStallsDoNotAddUp() =
		runTest {
			val watch = watch()
			repeat(2) {
				watch.stalled()
				pass(StandbyStallWatch.PATIENCE_MS - 1)
				watch.settle()
			}
			pass(StandbyStallWatch.PATIENCE_MS)
			assertEquals(0, givenUp)
		}

	@Test
	fun aRepeatedReportOfOneStallDoesNotRestartTheClock() =
		runTest {
			val watch = watch()
			watch.stalled()
			pass(StandbyStallWatch.PATIENCE_MS - 1)
			watch.stalled()
			pass(1)
			assertEquals(1, givenUp)
		}
}
