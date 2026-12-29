// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import kotlin.test.Test
import kotlin.test.assertEquals

class ReasonNamesTest {
	@Test
	fun everyReasonStandsInOneGroup() {
		val grouped: List<ReasonCode> = REASON_CODES.values.flatten()

		assertEquals(ReasonCode.entries.toList(), grouped.sortedBy { it.ordinal })
	}

	@Test
	fun theTextKeyOfAReasonNamesItsCode() {
		val reason: ReasonCode = ReasonCode.SOURCE_MISSING

		assertEquals("core.reason.${reason.id}", reasonTextKey(reason))
	}

	@Test
	fun anHttpStatusIsOneReason() {
		val statuses = listOf(0, 401, 403, 404, 410, 500, 503, 418, 429)

		assertEquals(
			listOf(
				ReasonCode.NETWORK_UNREACHABLE,
				ReasonCode.ACCESS_DENIED,
				ReasonCode.ACCESS_DENIED,
				ReasonCode.SOURCE_MISSING,
				ReasonCode.SOURCE_MISSING,
				ReasonCode.SERVER_ERROR,
				ReasonCode.SERVER_ERROR,
				ReasonCode.UNEXPLAINED_ERROR,
				ReasonCode.SERVER_BUSY,
			),
			statuses.map { reasonOfStatus(it) },
		)
	}
}
