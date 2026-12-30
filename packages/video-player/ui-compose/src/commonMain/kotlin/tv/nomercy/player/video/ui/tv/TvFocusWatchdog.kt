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
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.focus.FocusRequester
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

internal val LocalTvRecovery = compositionLocalOf<TvRecovery?> { null }

internal class TvRecovery(
	private val root: FocusRequester,
) {
	var prompt: FocusRequester? = null

	fun request() {
		if (prompt?.requestFocus() != true) root.requestFocus()
	}
}

@Composable
internal fun TvFocusWatchdog(
	recovery: TvRecovery,
	hasFocus: () -> Boolean,
) {
	LaunchedEffect(recovery) {
		if (!hasFocus()) recovery.request()
		while (true) {
			if (hasFocus()) snapshotFlow(hasFocus).first { !it }
			recoverFocus(recovery, hasFocus)
			if (!hasFocus()) delay(BACKOFF_MS)
		}
	}
}

private suspend fun recoverFocus(
	recovery: TvRecovery,
	hasFocus: () -> Boolean,
) {
	repeat(MAX_FRAMES) {
		withFrameNanos {}
		// A newly placed row may have taken focus during this frame.
		if (hasFocus()) return
		recovery.request()
	}
}

internal const val MAX_FRAMES = 30
internal const val BACKOFF_MS = 500L
