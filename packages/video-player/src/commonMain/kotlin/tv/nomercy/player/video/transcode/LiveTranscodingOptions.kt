// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.transcode

public data class LiveTranscodingOptions(
	/** The server that owns the job, typically a WebSocket. Null leaves the plugin inert. */
	@Deprecated("Use wsUrl", ReplaceWith("wsUrl"))
	val controlUrl: String? = null,
	/** How long a seek waits for the encoder to reach it before going through anyway. */
	val seekTimeoutMs: Long = DEFAULT_SEEK_TIMEOUT_MS,
	/** How many seconds beyond the position the encoder should stay ahead. */
	val resumeAheadSeconds: Double = DEFAULT_RESUME_AHEAD_SECONDS,
	/** The rung to ask the encoder for. Null lets the server decide. */
	val preferredHeight: Int? = null,
	/** Takes precedence over [controlUrl] when both are supplied. */
	val wsUrl: String? = null,
)

private const val DEFAULT_SEEK_TIMEOUT_MS = 10_000L
private const val DEFAULT_RESUME_AHEAD_SECONDS = 5.0
