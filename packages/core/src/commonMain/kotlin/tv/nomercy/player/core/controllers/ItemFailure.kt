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
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.core.ports.EngineFailure

internal val PlayerContext.loadFailed: Boolean get() = gaveUp == loadsRequested

internal fun PlayerContext.stopFailedLoad(
	item: PlaylistItem?,
	mayResume: Boolean = false,
) {
	if (loadFailed) return

	// Stop can itself send engine events. Close this load before calling it.
	gaveUp = loadsRequested
	canResume = mayResume
	val wasPlaying = playState == PlayState.PLAYING
	if (wasPlaying) playState = PlayState.PAUSED
	bufferState = BufferState.IDLE
	// A missing tail has already paused the engine so the viewer can seek back.
	if (!missingTail.pausedAtGap) {
		loadedItemId = null
		failedOpen = item
		if (!canResume) backend?.stop()
	}
	transitionPhase(PlayerPhase.PAUSED)
	if (wasPlaying && item?.id == playedItemId) emit(CoreEvents.Pause, PlaySource(ActionSource.BACKEND_SETTLE))
}

internal fun PlayerContext.blocksAfterFailure(event: String): Boolean {
	val returning = event == CanonicalBackendEvent.PLAYING && canResume
	return loadFailed && !returning
}

internal fun PlayerContext.resumeFailedLoad() {
	if (!loadFailed) return
	gaveUp = null
	loadedItemId = failedOpen?.id
	failedOpen = null
	transitionPhase(PlayerPhase.STARTING)
	announceEnginePlay()
}

internal fun PlayerContext.failCurrent(
	ending: PlayerErrorEvent,
	engine: EngineFailure?,
) {
	if (loadFailed) return
	val item = queue.current() ?: engineItem
	if (item == null) return emit(CoreEvents.Error, ending)
	val reason: Map<String, Any?> = ending.reason?.let { mapOf("reason" to it.id) }.orEmpty()
	emitItemFailed(
		item,
		PlayerError(
			code = ending.code,
			scope = ending.scope,
			message = ending.message,
			context = ending.context + reason,
		),
		ending,
		engine?.mayResume == true,
	)
}
