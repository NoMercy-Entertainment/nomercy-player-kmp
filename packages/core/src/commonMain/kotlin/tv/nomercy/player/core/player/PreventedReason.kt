// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.player

/** Reason sent with a prevented action. */
public enum class PreventedReason(
	public val id: String,
) {
	/** A listener called preventDefault. */
	LISTENER_PREVENTED("listener-prevented"),

	/** A delay hook rejected. */
	DELAY_REJECTED("delay-rejected"),

	/** A delay hook never settled in time. */
	DELAY_TIMEOUT("delay-timeout"),
	BACKEND_REFUSED("backend-refused"),
	NOTHING_LOADED("nothing-loaded"),
}
