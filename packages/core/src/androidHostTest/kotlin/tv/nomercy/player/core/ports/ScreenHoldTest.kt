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
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ScreenHoldTest {
	private class Engine {
		var asked = false
		var waits = 0
		val sets: MutableList<Boolean> = mutableListOf()
	}

	private val engine = Engine()

	private fun TestScope.hold(): ScreenHold =
		ScreenHold(
			scope = backgroundScope,
			asked = { engine.asked },
			ask = { play ->
				engine.asked = play
				engine.sets += play
			},
			waiting = { engine.waits++ },
		)

	@Test
	fun aPlayingFilmIsHeldAndGoesOnWhenTheScreenIsThere() =
		runTest {
			val hold = hold()
			engine.asked = true

			hold.begin()

			assertEquals(listOf(false), engine.sets)
			assertEquals(1, engine.waits)
			assertTrue(hold.wantsToPlay)

			hold.end()

			assertEquals(listOf(false, true), engine.sets)
			assertFalse(hold.isHolding)
		}

	@Test
	fun playAskedDuringTheHoldStartsOnlyWhenItEnds() =
		runTest {
			val hold = hold()
			hold.begin()

			assertTrue(hold.play())
			assertEquals(emptyList(), engine.sets)

			hold.end()

			assertEquals(listOf(true), engine.sets)
		}

	@Test
	fun aPauseDuringTheHoldStaysAPause() =
		runTest {
			val hold = hold()
			engine.asked = true
			hold.begin()

			assertTrue(hold.pause())
			hold.end()

			assertEquals(listOf(false), engine.sets)
		}

	@Test
	fun withoutAHoldPlayAndPauseAreNotItsBusiness() =
		runTest {
			val hold = hold()

			assertFalse(hold.play())
			assertFalse(hold.pause())
			assertFalse(hold.remind())
		}

	@Test
	fun aScreenThatNeverAnswersIsWaitedForNoLongerThanTheLimit() =
		runTest {
			val hold = hold()
			engine.asked = true
			hold.begin()

			advanceTimeBy(1_999)
			assertTrue(hold.isHolding)
			advanceTimeBy(2)

			assertFalse(hold.isHolding)
			assertEquals(listOf(false, true), engine.sets)
		}

	@Test
	fun aDroppedHoldStartsNothing() =
		runTest {
			val hold = hold()
			engine.asked = true
			hold.begin()

			hold.drop()
			advanceTimeBy(5_000)

			assertEquals(listOf(false), engine.sets)
		}

	@Test
	fun aLimitOfZeroNeverHolds() =
		runTest {
			val hold = hold()
			hold.limitMs = 0
			engine.asked = true

			hold.begin()

			assertFalse(hold.isHolding)
			assertEquals(emptyList(), engine.sets)
		}
}
