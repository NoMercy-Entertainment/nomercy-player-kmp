// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.cast

import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals

// A phone with no Google Cast set up: the Cast context throws, which is a failure a test can have.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ChromecastCastWakerTest {
	@Test
	fun aWakeThatFailsSaysSoInsteadOfOnlyAnsweringNoRoute() =
		runBlocking {
			val waker = ChromecastCastWaker(RuntimeEnvironment.getApplication())
			val seen = mutableListOf<Pair<String, String?>>()
			waker.observeFailures { seen += it.code to it.message }

			val outcome = waker.wake("device-a")

			assertEquals(WakeOutcome.NO_ROUTE, outcome)
			assertEquals(listOf<Pair<String, String?>>("cast:receiver/launch-failed" to "cast-wake-failed"), seen)
		}
}
