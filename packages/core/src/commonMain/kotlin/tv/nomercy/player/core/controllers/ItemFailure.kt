// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import tv.nomercy.player.core.errors.PlayerError
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.PlaySource
import tv.nomercy.player.core.events.PlayerErrorEvent
import tv.nomercy.player.core.media.PlaylistItem
import tv.nomercy.player.core.player.ActionSource
import tv.nomercy.player.core.player.PlayState

// The engine is not paused here: a line that comes back still plays on by itself.
internal fun PlayerContext.stopSayingPlaying() {
	if (playState != PlayState.PLAYING) return

	playState = PlayState.PAUSED
	pausedForFailure = loadsRequested
	emit(CoreEvents.Pause, PlaySource(ActionSource.BACKEND_SETTLE))
}

/** True once, when the engine plays on after a failure made the player say it paused. */
internal fun PlayerContext.takePlaysAgain(): Boolean {
	val isAgain: Boolean = playState == PlayState.PAUSED && pausedForFailure == loadsRequested
	if (isAgain) pausedForFailure = null
	return isAgain
}

/** An error nothing recovers from fails the current item too. */
internal fun PlayerContext.failCurrent(ending: PlayerErrorEvent) {
	val item: PlaylistItem = queue.current() ?: engineItem ?: return
	// A title that never played was never announced as playing, so there is no pause to send.
	if (item.id != playedItemId && playState == PlayState.PLAYING) playState = PlayState.PAUSED

	val reason: Map<String, Any?> = ending.reason?.let { mapOf("reason" to it.id) }.orEmpty()
	emitItemFailed(
		item,
		PlayerError(
			code = ending.code,
			scope = ending.scope,
			message = ending.message,
			context = ending.context + reason,
		),
	)
}
