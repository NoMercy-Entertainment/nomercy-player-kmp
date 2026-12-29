// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.errors.CoreErrorCodes
import tv.nomercy.player.core.errors.StateError
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class CrossfadeWithoutSupportTest {
	private class NoPlannedStart : TransitionBackend {
		override fun supportsCrossfade(): Boolean = true

		override suspend fun loadSecondary(url: String): Unit = Unit

		override suspend fun primeSecondary(seekMs: Long): Unit = Unit

		override suspend fun crossfade(
			durationMs: Long,
			curve: CrossfadeCurve,
		): Unit = Unit

		override fun disposeSecondary(): Unit = Unit

		override fun secondaryGain(): Float = 0f

		override fun secondaryGain(value: Float): Unit = Unit
	}

	@Test
	fun aPlannedStartTheEngineCannotKeepNamesTheCrossfadeCode() =
		runTest {
			val failure =
				assertFailsWith<StateError> {
					NoPlannedStart().crossfade(3_000, CrossfadeCurve.EQUAL_POWER, atSeconds = 12.0)
				}

			assertEquals(CoreErrorCodes.CROSSFADE_UNSUPPORTED, failure.code)
		}
}
