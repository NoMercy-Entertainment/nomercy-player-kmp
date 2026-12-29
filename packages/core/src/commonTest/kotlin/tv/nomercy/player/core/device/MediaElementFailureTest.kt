// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import tv.nomercy.player.core.ports.EngineFailure
import kotlin.test.Test
import kotlin.test.assertEquals

/** The code a media element gives is kept, with the reason it proves. */
class MediaElementFailureTest {
	@Test
	fun theCodeAndItsReasonAreKept() {
		val failures: List<EngineFailure> = (1..4).map { mediaElementFailure(it, "text $it") }

		assertEquals(listOf("MediaError 1", "MediaError 2", "MediaError 3", "MediaError 4"), failures.map { it.code })
		assertEquals(
			listOf(
				ReasonCode.STOPPED_BY_USER,
				ReasonCode.NETWORK_UNREACHABLE,
				ReasonCode.MEASURED_DECODE_ERROR,
				ReasonCode.UNEXPLAINED_ERROR,
			),
			failures.map { it.reason },
		)
		assertEquals("text 3", failures[2].facts?.platform?.text)
	}
}
