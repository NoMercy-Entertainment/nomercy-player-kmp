// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import tv.nomercy.player.core.errors.ErrorFacts
import tv.nomercy.player.core.errors.PlatformAnswer
import tv.nomercy.player.core.errors.partOf
import tv.nomercy.player.core.errors.redacted
import tv.nomercy.player.core.ports.EngineFailure

// The same list as web's. Code 4 is left out: a browser gives it for a missing file too.
private val MEDIA_ERROR_REASONS: Map<Int, ReasonCode> =
	mapOf(
		1 to ReasonCode.STOPPED_BY_USER,
		2 to ReasonCode.NETWORK_UNREACHABLE,
		3 to ReasonCode.MEASURED_DECODE_ERROR,
	)

/** The failure of an HTML media element: [code] and [text] are those of its `MediaError`. */
public fun mediaElementFailure(
	code: Int?,
	text: String?,
): EngineFailure {
	val reason: ReasonCode = MEDIA_ERROR_REASONS[code] ?: ReasonCode.UNEXPLAINED_ERROR
	val word = "MediaError ${code ?: "unknown"}"
	val failure = EngineFailure(word, 0, reason)
	failure.facts =
		ErrorFacts(
			part = partOf(reason),
			platform = PlatformAnswer(code = word, text = text?.let(::redacted)),
		)
	return failure
}
