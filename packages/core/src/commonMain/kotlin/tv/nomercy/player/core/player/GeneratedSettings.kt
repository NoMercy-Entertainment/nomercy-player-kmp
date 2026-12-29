// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

// Generated from the player contract (nomercy-player-conformance, contract/source).
// Do not edit: change the source and run `yarn generate:code`.

package tv.nomercy.player.core.player

/** How long the player waits, and how much it gets over, before it ends with a reason. */
public class RecoveryLimits {
	/** A request that is open and sends nothing for this long ends the source. */
	public var silentPieceSeconds: Int = 45

	/** A picture that stands this long with nothing coming in ends the source. */
	public var noLineSeconds: Int = 140

	/** How long a sign-in that ran out halfway may take to renew. */
	public var signInSeconds: Int = 40

	/** This many missing pieces in a row end the source; fewer are skipped. */
	public var missingPiecesInARow: Int = 3

	/** Waiting this long while bytes still come in says `line_too_slow`. */
	public var slowLineSeconds: Int = 5

	/** How far a plain file jumps past a damaged place, times the jump count. */
	public var damagedSkipSeconds: Int = 1

	/** This many jumps in a row end a damaged plain file. */
	public var damagedSkipsInARow: Int = 5
}

internal object SettingDefaults {
	/** Playback pauses when the app or the page is no longer on screen. */
	const val PAUSE_WHEN_HIDDEN: Boolean = false

	/** The player asks the system for the sound output and gives way to a call. */
	const val AUDIO_FOCUS: Boolean = true

	/** After this many seconds a remembered refusal is asked about again. */
	const val ASK_AGAIN_AFTER_SECONDS: Int = 604800

	/** How long the film waits while the screen changes its rate; zero never waits. */
	const val SCREEN_CHANGE_LIMIT_MS: Int = 2000
}
