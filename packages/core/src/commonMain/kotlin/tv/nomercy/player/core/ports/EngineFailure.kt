// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import tv.nomercy.player.core.device.MeasuredFailure
import tv.nomercy.player.core.device.Part
import tv.nomercy.player.core.device.ReasonCode

/**
 * What an engine reports with [CanonicalBackendEvent.ERROR] when it knows the
 * HTTP status the server answered, or the reason.
 *
 * Reads as its [code] everywhere the payload is printed, so a listener that
 * treats the payload as the code string keeps working. [httpStatus] is what
 * next() reads to skip, refresh or raise a fatal.
 */
public data class EngineFailure(
	val code: String,
	/** 0 when no server answered. */
	val httpStatus: Int,
	/** Null when the engine does not know it. */
	val reason: ReasonCode? = null,
) {
	/** Called when no reload repairs it: only then is the source to blame. */
	internal var givenUp: (() -> Unit)? = null

	/** What failed, with the id of the offer. Null when the engine cannot tell which version it was. */
	internal var measured: MeasuredFailure? = null

	/** The part of the source that failed, for the error's context. Null when the engine cannot tell. */
	internal var part: Part? = null

	override fun toString(): String = code
}
