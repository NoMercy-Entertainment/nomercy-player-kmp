// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

// Generated from the player contract (nomercy-player-conformance, contract/source).
// Do not edit: change the source and run `yarn generate:code`.

package tv.nomercy.player.core.errors

/** Which part of the system an error came from. */
public enum class ScopeKind(
	public val token: String,
) {
	/** The player itself: queue, item, state, setup. */
	CORE("core"),

	/** The part that drives the sound or picture hardware. */
	BACKEND("backend"),

	/** The stream reader. */
	STREAM("stream"),

	/** A file of timed lines: lyrics, subtitles, thumbnails. */
	CUE("cue"),

	/** A request or its answer. */
	NETWORK("network"),

	/** Sign-in and permission. */
	AUTH("auth"),

	/** A plugin. */
	PLUGIN("plugin"),
}
