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
import tv.nomercy.player.core.player.BufferState
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.core.player.PlayerPhase

internal val PlayerContext.loadFailed: Boolean get() = gaveUp == loadsRequested

internal fun PlayerContext.stopFailedLoad(item: PlaylistItem?) {
	if (loadFailed) return

	// Stop can itself send engine events. Close this load before calling it.
	gaveUp = loadsRequested
	val wasPlaying = playState == PlayState.PLAYING
	if (wasPlaying) playState = PlayState.PAUSED
	bufferState = BufferState.IDLE
	// A missing tail has already paused the engine so the viewer can seek back.
	if (!missingTail.pausedAtGap) {
		loadedItemId = null
		failedOpen = item
		backend?.stop()
	}
	transitionPhase(PlayerPhase.PAUSED)
	if (wasPlaying && item?.id == playedItemId) emit(CoreEvents.Pause, PlaySource(ActionSource.BACKEND_SETTLE))
}

/** An error nothing recovers from fails the current item too. */
internal fun PlayerContext.failCurrent(ending: PlayerErrorEvent) {
	val item: PlaylistItem = queue.current() ?: engineItem ?: return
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
