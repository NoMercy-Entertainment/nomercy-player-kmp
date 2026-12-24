// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.subtitles

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private const val RELEASE_NS = 100 * NANOS_PER_MILLI
private const val MEASURED_LEAD_NS = 27 * NANOS_PER_MILLI
private const val TOO_LATE_MS = 95L
private const val AFTER_RELEASE_MS = 120L

@OptIn(ExperimentalCoroutinesApi::class)
class ReleaseGateTest {
	@Test
	fun publishesOneDisplayLeadBeforeTheRelease() =
		runTest {
			val gate = ReleaseGate({ currentTime * NANOS_PER_MILLI }, { delay(it) })
			gate.await(RELEASE_NS)
			assertEquals(RELEASE_NS - DISPLAY_LEAD_NS, currentTime * NANOS_PER_MILLI)
			assertEquals(MEASURED_LEAD_NS, DISPLAY_LEAD_NS)
		}

	@Test
	fun neverPublishesAfterTheRelease() =
		runTest {
			val gate = ReleaseGate({ currentTime * NANOS_PER_MILLI }, { delay(it) })
			gate.await(RELEASE_NS)
			assertTrue(currentTime * NANOS_PER_MILLI <= RELEASE_NS)
		}

	@Test
	fun aPictureNotReadyInTimePublishesAtOnce() =
		runTest {
			val gate = ReleaseGate({ currentTime * NANOS_PER_MILLI }, { delay(it) })
			delay(TOO_LATE_MS)
			gate.await(RELEASE_NS)
			assertEquals(TOO_LATE_MS, currentTime)
		}

	@Test
	fun aPictureRenderedAfterTheReleaseDoesNotWait() =
		runTest {
			val gate = ReleaseGate({ currentTime * NANOS_PER_MILLI }, { delay(it) })
			delay(AFTER_RELEASE_MS)
			gate.await(RELEASE_NS)
			assertEquals(AFTER_RELEASE_MS, currentTime)
		}
}
