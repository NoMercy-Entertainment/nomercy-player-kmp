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
import tv.nomercy.player.core.player.PlayerPhase
import tv.nomercy.player.core.player.PlayerState
import tv.nomercy.player.video.NMVideoPlayer
import kotlin.math.floor

private const val MILLIS_PER_SECOND = 1000
private const val MIN_WAIT_MS = 8L
private const val MAX_WAIT_MS = 250L
private const val CLOCK_TOLERANCE_SECONDS = 0.02

private fun frameSecond(seconds: Double): Double = floor(seconds + CLOCK_TOLERANCE_SECONDS)

// The whole second of the frame on screen, so the time label matches the picture.
// Only while playing: a paused or seeking label keeps the snapshot time.
internal fun presentedSecond(
	player: NMVideoPlayer,
	snapshot: PlayerState,
): Double {
	if (snapshot.phase == PlayerPhase.ENDED && snapshot.duration > 0) return snapshot.duration
	val steady: Boolean = snapshot.playState == PlayState.PLAYING && snapshot.phase != PlayerPhase.SEEKING
	if (!steady) return snapshot.time
	val presented: Double = player.presentedTime()
	return if (presented.isFinite() && presented >= 0.0) frameSecond(presented) else snapshot.time
}

// A scrub preview, when there is one, beats the frame on screen.
internal fun shownSecond(
	preview: Float?,
	player: NMVideoPlayer,
	snapshot: PlayerState,
): Double = preview?.toDouble() ?: presentedSecond(player, snapshot)

// Moves once per displayed second while playing; read it to recompose on that beat.
@Composable
internal fun rememberPresentedSecondKey(
	player: NMVideoPlayer,
	playing: Boolean,
): Double {
	var second: Double by remember(player) { mutableStateOf(Double.NaN) }
	LaunchedEffect(player, playing) {
		while (playing) {
			val frame = player.presentedTime()
			val usable = frame.isFinite() && frame >= 0.0
			second = if (usable) frameSecond(frame) else Double.NaN
			// Wake at the next second boundary, not every frame; the cap bounds drift at speed != 1.
			val remaining = second + 1 - CLOCK_TOLERANCE_SECONDS - frame
			val untilNext = if (usable) (remaining * MILLIS_PER_SECOND).toLong() else MAX_WAIT_MS
			delay(untilNext.coerceIn(MIN_WAIT_MS, MAX_WAIT_MS))
		}
	}
	return second
}
