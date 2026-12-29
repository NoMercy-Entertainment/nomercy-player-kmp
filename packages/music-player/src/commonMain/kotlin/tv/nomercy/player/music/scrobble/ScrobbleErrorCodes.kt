// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

// Generated from the player contract (nomercy-player-conformance, contract/source).
// Do not edit: change the source and run `yarn generate:code`.

package tv.nomercy.player.music.scrobble

/** Why a listen did not reach the service. */
public object ScrobbleErrorCodes {
	/** The service refused the "now playing" call. */
	public const val NOW_PLAYING_FAILED: String = "plugin:scrobble/now-playing-failed"

	/** The service refused the finished play. */
	public const val SCROBBLE_FAILED: String = "plugin:scrobble/scrobble-failed"

	/** Every code of this object. */
	public val all: Set<String> =
		setOf(
			NOW_PLAYING_FAILED,
			SCROBBLE_FAILED,
		)
}
