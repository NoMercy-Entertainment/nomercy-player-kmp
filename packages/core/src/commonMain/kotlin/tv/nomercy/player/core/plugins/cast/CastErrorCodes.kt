// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

// Generated from the player contract (nomercy-player-conformance, contract/source).
// Do not edit: change the source and run `yarn generate:code`.

package tv.nomercy.player.core.plugins.cast

/**
 * The codes a cast failure carries. A refused sign-in function uses `core:auth/refresh-failed` and
 * a receiver that cannot play uses `core:media/load-failed`.
 */
public object CastErrorCodes {
	/** Google Cast cannot start on this device. */
	public const val DISCOVERY_FAILED: String = "cast:discovery/failed"

	/** The app gave the player no cast session. */
	public const val UNSUPPORTED: String = "cast:receiver/unsupported"

	/** The receiver app did not start. */
	public const val LAUNCH_FAILED: String = "cast:receiver/launch-failed"

	/** The receiver app did not start in time. */
	public const val LAUNCH_TIMEOUT: String = "cast:receiver/launch-timeout"

	/** The receiver did not answer a load. */
	public const val NO_ANSWER: String = "cast:receiver/no-ack"

	/** The receiver refused a load, a command or a message. */
	public const val REFUSED: String = "cast:command/refused"

	/** A session ended with an error, or a saved one could not come back. */
	public const val SESSION_LOST: String = "cast:session/lost"

	/** A message cannot be read. It is skipped and the connection stays. */
	public const val UNREADABLE: String = "cast:message/unreadable"
}
