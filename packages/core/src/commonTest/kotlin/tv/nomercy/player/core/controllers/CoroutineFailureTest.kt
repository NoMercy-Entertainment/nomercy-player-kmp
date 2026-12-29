// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import tv.nomercy.player.core.errors.CoreErrorCodes
import tv.nomercy.player.core.errors.PlayerError
import tv.nomercy.player.core.errors.stateError
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class CoroutineFailureTest {
	@Test
	fun aPlayerErrorKeepsItsOwnCode() {
		val error: PlayerError = stateError(CoreErrorCodes.PLATFORM_CONTEXT_MISSING, "no context")

		assertSame(error, coroutineFailure(error))
	}

	@Test
	fun anythingElseIsReportedWithWhatItThrew() {
		val cause = IllegalStateException("surface gone")

		val error: PlayerError = coroutineFailure(cause)

		assertEquals(CoreErrorCodes.CLEANUP_FAILED, error.code)
		assertSame(cause, error.cause)
	}
}
