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

// The class the platform throws from Android 12 on; a host JVM has no real one.
private class ForegroundServiceStartNotAllowedException : IllegalStateException()

class ServiceRefusalTest {
	@Test
	fun fromAndroid12ABackgroundStartRefusalIsNamed() {
		assertEquals(
			"background-start-not-allowed",
			serviceRefusalReason(ForegroundServiceStartNotAllowedException(), sdk = 31),
		)
	}

	@Test
	fun anyOtherFailureIsAFailedStart() {
		assertEquals("start-failed", serviceRefusalReason(SecurityException(), sdk = 34))
		assertEquals("start-failed", serviceRefusalReason(ForegroundServiceStartNotAllowedException(), sdk = 30))
	}
}
