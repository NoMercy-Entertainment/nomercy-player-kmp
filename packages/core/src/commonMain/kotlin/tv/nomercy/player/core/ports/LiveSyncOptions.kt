// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

/**
 * How a live stream stays near the live edge: target latency, catch-up speed and forward buffer.
 * Applies to live only.
 */
public data class LiveSyncOptions(
	/** Seconds behind the live edge the player aims for. */
	val targetLatency: Double = DEFAULT_LIVE_TARGET_LATENCY,
	/** Highest playback rate used to catch up to the target; 1 turns catch-up off. */
	val maxCatchUpRate: Double = DEFAULT_MAX_CATCH_UP_RATE,
	/** Seconds of media kept buffered ahead of the playhead on a live stream. */
	val forwardBuffer: Double = DEFAULT_LIVE_FORWARD_BUFFER,
)

/** The live half of a video backend. An engine that cannot tell or cannot follow keeps the defaults. */
public interface LiveStreamBackend {
	/** Whether the playlist that plays is still open. */
	public fun isLive(): Boolean = false

	/** How to follow a live stream, from the next load on. A film is not touched. */
	public fun setLiveSync(options: LiveSyncOptions) {}
}

private const val DEFAULT_LIVE_TARGET_LATENCY = 6.0
private const val DEFAULT_MAX_CATCH_UP_RATE = 1.05
private const val DEFAULT_LIVE_FORWARD_BUFFER = 12.0
