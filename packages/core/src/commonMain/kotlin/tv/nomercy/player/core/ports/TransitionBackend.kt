// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import tv.nomercy.player.core.errors.CoreErrorCodes
import tv.nomercy.player.core.errors.stateError

// Playing the next track before the current one finishes.
//
// Kept separate from MediaBackend because most engines cannot do it and
// pretending otherwise would mean every video backend writing no-ops. An engine
// that can says so through [supportsCrossfade], and the transition strategy
// falls back to a hard cut when it cannot.
@Suppress("ComplexInterface")
public interface TransitionBackend {
	public fun supportsCrossfade(): Boolean

	public suspend fun loadSecondary(url: String)

	// Headers carry the listener's sign-in for a file the engine fetches itself.
	// An engine that cannot attach them loads bare; the server's 401 then fails the load.
	public suspend fun loadSecondary(
		url: String,
		headers: Map<String, String>,
	): Unit = loadSecondary(url)

	// Decoding the first frames before the fade starts is what stops a
	// crossfade beginning with silence.
	public suspend fun primeSecondary(seekMs: Long = 0L)

	// Whether the second track would sound at once. An engine that learns late of a failed
	// load answers false, and the caller loads the track the ordinary way.
	public fun secondaryReady(): Boolean = true

	public suspend fun crossfade(
		durationMs: Long,
		curve: CrossfadeCurve,
	)

	// Seconds on the engine's own clock, the one a planned crossfade start is read on.
	// Null: this engine cannot start a crossfade at a planned time.
	public fun audioClock(): Double? = null

	// [atSeconds] null starts now. Disposing the secondary while the fade waits resolves
	// it at once, without a promote.
	public suspend fun crossfade(
		durationMs: Long,
		curve: CrossfadeCurve,
		atSeconds: Double?,
	) {
		if (atSeconds != null) {
			throw stateError(
				CoreErrorCodes.CROSSFADE_UNSUPPORTED,
				"This engine cannot start a crossfade at a planned time.",
			)
		}
		crossfade(durationMs, curve)
	}

	public fun disposeSecondary()

	public fun secondaryGain(): Float

	public fun secondaryGain(value: Float)
}
