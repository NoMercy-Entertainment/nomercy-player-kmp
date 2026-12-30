// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.music.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import kotlinx.coroutines.CoroutineScope
import tv.nomercy.player.core.media.PlaylistItem
import tv.nomercy.player.music.NMMusicPlayer

// The drop-in music player.
//
// Collapsed by default, because that is what a music player is most of the time:
// a row at the bottom of an application that is doing something else. A listener
// opens it to choose something and closes it again; the row is where they spend
// the session.
//
// Both views are drawn from the same state and the same commands. They disagree
// about layout and cannot disagree about what is playing, which is the failure
// two separately-bound views produce: a full player showing the track before
// last because it read a different source.
@Composable
public fun NMMusicPlayerView(
	player: NMMusicPlayer,
	modifier: Modifier = Modifier,
	strings: MusicStrings = MusicStrings(),
	trackOf: (PlaylistItem?) -> MusicTrack? = ::musicTrackOf,
	artwork: @Composable (MusicChromeState) -> Unit = {},
) {
	val scope: CoroutineScope = rememberCoroutineScope()
	val state: MusicChromeState = rememberMusicChromeState(player, trackOf)
	val commands: MusicCommands = remember(player, scope) { musicCommandsOf(player, scope) }

	var expanded by remember { mutableStateOf(false) }
	var opened by remember { mutableStateOf(false) }
	val remote =
		modifier.fillMaxWidth().onPreviewKeyEvent { event ->
			val back = event.key == Key.Back || event.key == Key.Escape
			val collapse = expanded && back
			if (collapse && event.type == KeyEventType.KeyDown) expanded = false
			collapse
		}
	Box(modifier = remote) {
		AnimatedVisibility(visible = !expanded, enter = fadeIn(), exit = fadeOut()) {
			val expand = {
				opened = true
				expanded = true
			}
			MiniPlayer(state, commands, musicEntry(opened && !expanded), strings, expand, artwork)
		}

		AnimatedVisibility(visible = expanded, enter = fadeIn(), exit = fadeOut()) {
			FullPlayer(state, commands, musicEntry(expanded), strings, { expanded = false }, artwork)
		}
	}
}

@Composable
private fun musicEntry(enter: Boolean): Modifier {
	val target = remember { FocusRequester() }
	LaunchedEffect(enter) {
		if (enter) target.requestFocus()
	}
	return Modifier.focusRequester(target).focusGroup()
}
