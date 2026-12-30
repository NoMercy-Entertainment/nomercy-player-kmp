// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.tv

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.focus.FocusRequester
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

@Composable
internal fun TvFocusWatchdog(
	root: FocusRequester,
	hasFocus: () -> Boolean,
) {
	LaunchedEffect(root) {
		if (!hasFocus()) root.requestFocus()
		while (true) {
			if (hasFocus()) snapshotFlow(hasFocus).first { !it }
			recoverFocus(root, hasFocus)
			if (!hasFocus()) delay(BACKOFF_MS)
		}
	}
}

private suspend fun recoverFocus(
	root: FocusRequester,
	hasFocus: () -> Boolean,
) {
	repeat(MAX_FRAMES) {
		withFrameNanos {}
		// A newly placed row may have taken focus during this frame.
		if (hasFocus()) return
		root.requestFocus()
	}
}

internal const val MAX_FRAMES = 30
internal const val BACKOFF_MS = 500L
