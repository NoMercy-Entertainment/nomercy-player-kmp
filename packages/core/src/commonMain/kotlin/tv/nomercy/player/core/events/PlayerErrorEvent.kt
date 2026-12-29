// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

// Generated from the player contract (nomercy-player-conformance, contract/source).
// Do not edit: change the source and run `yarn generate:code`.

package tv.nomercy.player.core.events

import tv.nomercy.player.core.device.ReasonCode
import tv.nomercy.player.core.errors.ErrorScope
import tv.nomercy.player.core.errors.Severity

/** What the four severity tiers and every *Error event give a listener. */
public data class PlayerErrorEvent(
	val code: String,
	val message: String,
	val severity: Severity,
	val scope: ErrorScope,
	val suggestion: String? = null,
	val context: Map<String, Any?> = emptyMap(),
	/** Why playback failed. Null when the engine does not know it, or when no source failed. */
	val reason: ReasonCode? = null,
) {
	/** The typed place where it happened. The same value as [scope]. */
	public var where: ErrorScope? = scope

	/** How many times in a row it came. Set on the failures of a report, not on a live event. */
	public var count: Int? = null

	/** The id of the server answer. It links to the server log. Null: the server sent none. */
	public var traceId: String? = context["traceId"] as? String
}
