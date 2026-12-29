// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.errors

/** True when [cause] holds the request itself, so that its fields sign somebody in whatever its words say. */
internal expect fun carriesRequest(cause: Throwable): Boolean

/** Puts where [from] was thrown on [to]. Returns the lines to print instead, where a platform cannot set them. */
internal expect fun keepStack(
	from: Throwable,
	to: Throwable,
): String

/** The cleaned copy of a failure. It prints as the type that it copies. */
private class RedactedCause(
	private val type: String,
	message: String?,
	cause: Throwable?,
) : Exception(message, cause) {
	var trace: String = ""

	override fun toString(): String = type + message?.let { ": $it" }.orEmpty() + trace
}

/** [cause] without anything that signs somebody in, under it and beside it too. A clean one comes back as itself. */
internal fun safeCause(cause: Throwable): Throwable = safeCause(cause, mutableMapOf()) ?: cause

/** The lines of a printed stack that say where, without what was said. */
internal fun framesOf(error: Throwable): String =
	error
		.stackTraceToString()
		.lineSequence()
		.drop(1)
		.takeWhile { !it.startsWith("Caused by") }
		.filter { it.isNotBlank() }
		.joinToString("") { "\n" + redacted(it) }

// Null: this one is being copied already, a chain that goes round.
private fun safeCause(
	cause: Throwable,
	seen: MutableMap<Throwable, Throwable?>,
): Throwable? {
	if (cause in seen) return seen[cause]
	seen[cause] = null
	val below: Throwable? = cause.cause?.let { safeCause(it, seen) }
	val beside: List<Throwable> = cause.suppressedExceptions.mapNotNull { safeCause(it, seen) }
	val isClean: Boolean = below === cause.cause && beside == cause.suppressedExceptions && !tellsASecret(cause)
	val safe: Throwable = if (isClean) cause else copyOf(cause, below, beside)
	seen[cause] = safe
	return safe
}

private fun copyOf(
	cause: Throwable,
	below: Throwable?,
	beside: List<Throwable>,
): Throwable {
	val message: String? = cause.message?.let(::redacted)
	val copy: Throwable =
		if (cause is PlayerError) {
			playerErrorCopy(cause, message, below).also { keepStack(cause, it) }
		} else {
			RedactedCause(cause::class.simpleName ?: "Throwable", message, below)
				.also { it.trace = keepStack(cause, it) }
		}
	beside.forEach { copy.addSuppressed(it) }
	return copy
}

// A reader still asks a player error for its code and its part.
private fun playerErrorCopy(
	error: PlayerError,
	message: String?,
	below: Throwable?,
): PlayerError {
	val copy =
		PlayerError(error.code, error.scope, error.severity, message, below, error.context, error.suggestion)
	if (error.isHandled()) copy.markHandled()
	return copy
}

private fun tellsASecret(cause: Throwable): Boolean =
	carriesRequest(cause) || holdsASecret(cause.toString()) || cause.message?.let(::holdsASecret) == true

private fun holdsASecret(text: String): Boolean = redacted(text) != text
