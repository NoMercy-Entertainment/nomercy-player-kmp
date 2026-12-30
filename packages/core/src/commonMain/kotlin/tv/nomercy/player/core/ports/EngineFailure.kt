// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import tv.nomercy.player.core.InternalPlayerApi
import tv.nomercy.player.core.device.MeasuredFailure
import tv.nomercy.player.core.device.Part
import tv.nomercy.player.core.device.ReasonCode
import tv.nomercy.player.core.errors.ERROR_FACTS
import tv.nomercy.player.core.errors.ErrorFacts
import tv.nomercy.player.core.events.StreamError
import tv.nomercy.player.core.net.HttpStatus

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

	/** The engine refused the format before it played, for an engine that names no [measured]. */
	internal var isFromStart: Boolean = false

	/** The part of the source that failed, for the error's context. Null when the engine cannot tell. */
	internal var part: Part? = null

	/** What a developer needs to solve it. Null when the engine gathers nothing. */
	internal var facts: ErrorFacts? = null

	/** The engine knows that loading again does not repair it. */
	internal var isFinal: Boolean = false

	// A spent retry budget can still leave a live engine waiting for the line.
	internal var mayResume: Boolean =
		reason == ReasonCode.NETWORK_UNREACHABLE ||
			reason == ReasonCode.SERVER_ERROR ||
			reason == ReasonCode.SERVER_BUSY ||
			(reason == null && httpStatus >= HttpStatus.INTERNAL_SERVER_ERROR)

	/** The piece of a finished source that is not there. Null when the failure is something else. */
	internal var lostPiece: LostPiece? = null

	override fun toString(): String = code
}

/** For a test that scripts an engine. */
@InternalPlayerApi
public fun scriptedEngineFailure(
	code: String,
	httpStatus: Int,
	reason: ReasonCode,
	part: Part?,
): EngineFailure {
	val failure = EngineFailure(code, httpStatus, reason)
	failure.part = part
	failure.facts = ErrorFacts(part = part)
	return failure
}

/** For a test that scripts an engine that plays through a damaged place and only tells it. */
@InternalPlayerApi
public fun tellScriptedDamage(
	fire: (String, Any?) -> Unit,
	atSeconds: Double,
	part: Part?,
) {
	fire(CanonicalBackendEvent.SOURCE_DAMAGED, Damage(atSeconds, part ?: Part.VIDEO_DECODER))
}

/** The marks the player recovers by, as a device engine sets them. */
@InternalPlayerApi
public fun EngineFailure.marked(
	isFinal: Boolean,
	lostSeconds: ClosedFloatingPointRange<Double>?,
): EngineFailure {
	this.isFinal = isFinal
	lostPiece = lostSeconds?.let { LostPiece(it.start, it.endInclusive) }
	return this
}

/** A piece the server does not have, by its place in the source. */
internal data class LostPiece(
	val startSeconds: Double,
	val endSeconds: Double,
)

/** A `stream:error` that says why. A bare word from an engine reads as unexplained. */
internal fun streamError(
	details: String,
	fatal: Boolean,
	failure: EngineFailure?,
): StreamError =
	StreamError(details, fatal).also {
		it.reason = failure?.reason ?: ReasonCode.UNEXPLAINED_ERROR
		it.context = failure.factsContext()
	}

/** The context entry an error built from this failure carries. */
internal fun EngineFailure?.factsContext(): Map<String, Any?> = this?.facts?.let { mapOf(ERROR_FACTS to it) }.orEmpty()
