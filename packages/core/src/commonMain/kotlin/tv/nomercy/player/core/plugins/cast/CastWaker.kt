// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.plugins.cast

import tv.nomercy.player.core.events.CastTarget

public enum class WakeOutcome {
	AWOKE,
	WAKE_SENT,
	CAST_FALLBACK,
	NO_ROUTE,
	UNSUPPORTED,
	LAUNCH_REFUSED,
}

public interface CastWaker {
	// Start looking for routes before anyone asks. Route discovery takes a
	// couple of seconds and a viewer who has just pressed cast should not spend
	// them watching a spinner.
	public suspend fun warmUp()

	public suspend fun wake(deviceId: String): WakeOutcome

	public suspend fun wake(target: CastTarget): WakeOutcome = wake(target.id)

	// Hear why a wake failed. The returned function stops listening.
	public fun observeFailures(listener: (CastException) -> Unit): () -> Unit = {}
}

// The waker for a platform that has no panel to wake.
public open class UnsupportedCastWaker : CastWaker {
	override suspend fun warmUp(): Unit = Unit

	override suspend fun wake(deviceId: String): WakeOutcome = WakeOutcome.UNSUPPORTED
}
