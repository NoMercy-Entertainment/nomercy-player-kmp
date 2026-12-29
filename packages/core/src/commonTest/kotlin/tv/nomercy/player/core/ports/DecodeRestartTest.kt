// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DecodeRestartTest {
	private val restart = DecodeRestart()

	@Test
	fun theFirstFailurePlaysOnFromTheSamePlace() {
		assertEquals(12.0, restart.startAt(12.0) { 14.0 })
	}

	@Test
	fun theSamePlaceAgainIsLeftOut() {
		restart.startAt(12.0) { 14.0 }

		assertEquals(14.0, restart.startAt(12.5) { 14.0 })
	}

	@Test
	fun aFailureElsewherePlaysOnFromThere() {
		restart.startAt(12.0) { 14.0 }

		assertEquals(40.0, restart.startAt(40.0) { 42.0 })
	}

	@Test
	fun withNothingPastThePlaceTheErrorStands() {
		restart.startAt(12.0) { null }

		assertNull(restart.startAt(12.0) { null })
		assertNull(restart.startAt(12.0) { 11.0 })
	}

	@Test
	fun aNewItemStartsClean() {
		restart.startAt(12.0) { 14.0 }

		restart.forget()

		assertEquals(12.0, restart.startAt(12.0) { 14.0 })
	}
}
