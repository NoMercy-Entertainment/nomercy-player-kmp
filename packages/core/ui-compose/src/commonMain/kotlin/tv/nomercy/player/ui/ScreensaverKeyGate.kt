// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type

/** Keep this on the window root while the screensaver opens and closes, before other key handlers. */
@Composable
public fun Modifier.screensaverKeyGate(
	showing: Boolean,
	onWake: () -> Unit,
): Modifier {
	val waking = remember { mutableSetOf<Key>() }
	return onPreviewKeyEvent { event ->
		val key = event.key
		when {
			event.type == KeyEventType.KeyUp -> waking.remove(key)
			key in waking -> true
			!showing || key in passThrough -> false
			event.type == KeyEventType.KeyDown -> {
				waking.add(key)
				onWake()
				true
			}
			else -> false
		}
	}
}

private val passThrough =
	setOf(
		Key.MediaPlay,
		Key.MediaPause,
		Key.MediaPlayPause,
		Key.MediaStop,
		Key.MediaNext,
		Key.MediaPrevious,
		Key.MediaRewind,
		Key.MediaFastForward,
		Key.HeadsetHook,
		Key.VolumeUp,
		Key.VolumeDown,
		Key.VolumeMute,
	)
