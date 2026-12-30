// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.events

import tv.nomercy.player.core.errors.safeCause

// Outcome of a dispatchBefore call. Read [data], not the value that was passed
// in: a listener may have reshaped it. [reason] is one of PreventReason
// whenever [prevented] is true, and null otherwise.
public data class BeforeDispatchResult<T>(
	val prevented: Boolean,
	val data: T,
	val reason: String?,
) {
	public var cause: Throwable? = null
		private set

	internal constructor(data: T, failure: DelayFailure) : this(true, data, failure.reason) {
		cause = failure.cause?.let(::safeCause)
	}
}

// String-identical to the web PreventedReason union. These values travel to
// the prevented-event payloads that consumers switch on, so they are contract,
// not implementation detail.
@Suppress("ktlint:standard:property-naming")
public object PreventReason {
	public const val ListenerPrevented: String = "listener-prevented"
	public const val DelayRejected: String = "delay-rejected"
	public const val DelayTimeout: String = "delay-timeout"
}

internal class DelayFailure(
	val reason: String,
	val cause: Throwable? = null,
)
