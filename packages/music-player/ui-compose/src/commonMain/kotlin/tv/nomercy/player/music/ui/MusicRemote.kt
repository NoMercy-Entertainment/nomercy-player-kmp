// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.music.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp

/** The line around the control the remote is on. An app gives its own. */
public val LocalMusicFocusRing: ProvidableCompositionLocal<BorderStroke> =
	staticCompositionLocalOf { BorderStroke(2.dp, Color.White) }

@Composable
internal fun Modifier.musicRemote(round: Boolean = false): Modifier {
	val focus = LocalFocusManager.current
	val ring = LocalMusicFocusRing.current
	var focused by remember { mutableStateOf(false) }
	val shape = if (round) CircleShape else RoundedCornerShape(8.dp)
	val target = if (focused) border(ring, shape) else this
	return target.onFocusChanged { focused = it.isFocused }.onPreviewKeyEvent { event ->
		val direction = event.direction()
		direction != null && focus.moveFocus(direction)
	}
}

private fun KeyEvent.direction(): FocusDirection? {
	if (type != KeyEventType.KeyDown) return null
	return when (key) {
		Key.DirectionUp -> FocusDirection.Up
		Key.DirectionDown -> FocusDirection.Down
		Key.DirectionLeft -> FocusDirection.Left
		Key.DirectionRight -> FocusDirection.Right
		else -> null
	}
}

@Composable
internal fun Modifier.remoteScrub(
	state: MusicChromeState,
	commands: MusicCommands,
): Modifier {
	if (state.durationSeconds <= 0.0) return this
	return onPreviewKeyEvent { event ->
		val step =
			when (event.direction()) {
				FocusDirection.Left -> -commands.seekStep()
				FocusDirection.Right -> commands.seekStep()
				else -> null
			}
		if (step != null) commands.seekTo((state.timeSeconds + step).coerceIn(0.0, state.durationSeconds))
		step != null
	}.musicRemote().focusable()
}
