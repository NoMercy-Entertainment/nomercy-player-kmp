// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.subtitles

import android.util.Log

private const val TAG = "AssCadence"

internal actual object AssCadence {
	actual val enabled: Boolean by lazy { Log.i(TAG, "probe enabled"); true }

	actual fun nowNs(): Long = if (enabled) System.nanoTime() else 0L

	// Info, not debug: the app's R8 rules strip Log.d and Log.v in release and perf builds.
	actual fun log(message: String) {
		Log.i(TAG, message)
	}
}
