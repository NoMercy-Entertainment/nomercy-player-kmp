// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

// Generated from the player contract (nomercy-player-conformance, contract/source).
// Do not edit: change the source and run `yarn generate:code`.

package tv.nomercy.player.music.lyrics

/** Why the lyrics of a track did not arrive. */
public object LyricsErrorCodes {
	/** The lyrics file could not be fetched. */
	public const val FETCH_FAILED: String = "plugin:lyrics/fetch-failed"

	/** No parser is registered for this lyrics format. */
	public const val NO_PARSER: String = "plugin:lyrics/no-parser"

	/** Every code of this object. */
	public val all: Set<String> =
		setOf(
			FETCH_FAILED,
			NO_PARSER,
		)
}
