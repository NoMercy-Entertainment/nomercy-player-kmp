// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

/** Why the system did not start the playback service. */
internal fun serviceRefusalReason(
	cause: Throwable,
	sdk: Int,
): String {
	// Matched by name: the class does not exist below Android 12.
	val isBackgroundStart = cause.javaClass.simpleName == "ForegroundServiceStartNotAllowedException"
	return if (sdk >= BACKGROUND_START_LIMITED_SDK && isBackgroundStart) "background-start-not-allowed" else "start-failed"
}

// Android 12: from here an app behind may not start a foreground service.
private const val BACKGROUND_START_LIMITED_SDK = 31
