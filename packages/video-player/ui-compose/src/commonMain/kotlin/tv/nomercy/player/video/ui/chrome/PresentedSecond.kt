// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.chrome

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.core.player.PlayerState
import tv.nomercy.player.video.NMVideoPlayer
import kotlin.math.floor

private const val MILLIS_PER_SECOND = 1000
private const val MIN_WAIT_MS = 8L
private const val MAX_WAIT_MS = 250L

// The whole second of the frame on screen, so the time label matches the picture.
// Only while playing: a paused or seeking label keeps the snapshot time.
internal fun presentedSecond(
	player: NMVideoPlayer,
	snapshot: PlayerState,
): Double {
	if (snapshot.playState != PlayState.PLAYING) return snapshot.time
	val presented: Double = player.presentedTime()
	return if (presented.isFinite() && presented >= 0.0) floor(presented) else snapshot.time
}

// Moves once per displayed second while playing; read it to recompose on that beat.
@Composable
internal fun rememberPresentedSecondKey(
	player: NMVideoPlayer,
	snapshot: PlayerState,
): Double {
	var second: Double by remember(player) { mutableStateOf(0.0) }
	val playing: Boolean = snapshot.playState == PlayState.PLAYING
	LaunchedEffect(player, playing) {
		while (playing) {
			second = presentedSecond(player, snapshot)
			// Wake at the next second boundary, not every frame; the cap bounds drift at speed != 1.
			val t: Double = player.presentedTime()
			val untilNext: Long =
				if (t.isFinite() && t >= 0.0) ((floor(t) + 1 - t) * MILLIS_PER_SECOND).toLong() else MAX_WAIT_MS
			delay(untilNext.coerceIn(MIN_WAIT_MS, MAX_WAIT_MS))
		}
	}
	return second
}
