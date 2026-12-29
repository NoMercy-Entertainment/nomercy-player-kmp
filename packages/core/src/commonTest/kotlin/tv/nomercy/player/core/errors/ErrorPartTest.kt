// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.errors

import tv.nomercy.player.core.device.ERROR_PARTS
import tv.nomercy.player.core.device.Part
import tv.nomercy.player.core.device.ReasonCode
import tv.nomercy.player.core.events.PlayerErrorEvent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** `error.part` and `partOfReason` answer what web answers. */
class ErrorPartTest {
	private fun event(
		reason: ReasonCode?,
		facts: ErrorFacts? = null,
	) = PlayerErrorEvent(
		code = "core:media/decode",
		message = "stopped",
		severity = Severity.ERROR,
		scope = ErrorScope.core(),
		context = facts?.let { mapOf(ERROR_FACTS to it) }.orEmpty(),
		reason = reason,
	)

	@Test
	fun onlyTheReasonsWebNamesAPartForHaveOne() {
		val named: Map<String, String> =
			ReasonCode.entries.mapNotNull { reason -> partOfReason(reason)?.let { reason.id to it.id } }.toMap()

		assertEquals(
			mapOf(
				"network_unreachable" to "line",
				"line_too_slow" to "line",
				"source_missing" to "server",
				"access_denied" to "server",
				"server_error" to "server",
				"server_busy" to "server",
				"source_corrupt" to "container",
				"source_protected" to "container",
				"engine_failed" to "engine",
			),
			named,
		)
	}

	@Test
	fun anErrorTakesTheGivenPartBeforeTheOneOfItsReason() {
		assertEquals(Part.SERVER, event(ReasonCode.SOURCE_MISSING).part)
		assertEquals(Part.LINE, event(ReasonCode.SOURCE_MISSING, ErrorFacts(part = Part.LINE)).part)
		assertNull(event(ReasonCode.MEASURED_DECODE_ERROR).part)
		assertNull(event(reason = null).part)
		assertEquals(Part.entries.toList(), ERROR_PARTS)
	}
}
