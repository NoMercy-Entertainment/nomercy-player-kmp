// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import tv.nomercy.player.core.device.Part
import tv.nomercy.player.core.device.ReasonCode
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.core.player.PlayerPhase
import tv.nomercy.player.core.ports.EngineFailure
import tv.nomercy.player.core.ports.MediaBackend

private const val TICK_MS = 1_000L

/** Less than this ahead of the playhead is nothing to play. */
private const val AHEAD_SECONDS = 0.5
private const val STALLED_CODE = "core:network/stalled"

/**
 * Ends an item whose line brings nothing: file or playlist, finished or live. Only bytes that
 * arrive start the count again, so a new request or a failed one does not.
 */
internal class StallWatch(
	private val ctx: PlayerContext,
	private val scope: CoroutineScope,
	private val end: (MediaBackend, EngineFailure) -> Unit,
) {
	private var count: Job? = null
	private var isHungry: Boolean = false

	/** The engine waits for data. */
	fun hungry(backend: MediaBackend) {
		isHungry = true
		resume(backend)
	}

	/** The viewer asked to play again, and the engine may still wait. */
	fun resume(backend: MediaBackend) {
		if (!isHungry || count?.isActive == true) return
		count = scope.launch { countSilence(backend) }
	}

	fun fed() {
		isHungry = false
		count?.cancel()
		count = null
	}

	private suspend fun countSilence(backend: MediaBackend) {
		var item: String? = ctx.loadedItemId
		var far: Double = reached(backend)
		var silent = 0
		while (true) {
			delay(TICK_MS)
			if (!isStarved(backend)) return
			val now: Double = reached(backend)
			silent = if (now > far || item != ctx.loadedItemId) 0 else silent + 1
			far = now
			item = ctx.loadedItemId
			if (silent >= limitSeconds(backend)) return stall(backend)
		}
	}

	// A pause or a stop of the viewer is no stall, and neither is a full buffer.
	private fun isStarved(backend: MediaBackend): Boolean =
		isHungry &&
			ctx.phase != PlayerPhase.PAUSED &&
			ctx.playState != PlayState.STOPPED &&
			backend.buffered() <= backend.currentTime() + AHEAD_SECONDS

	private fun reached(backend: MediaBackend): Double = maxOf(backend.buffered(), backend.currentTime())

	private fun limitSeconds(backend: MediaBackend): Int {
		val limits = ctx.recoveryLimits()
		return if (backend.isLineAway) limits.noLineSeconds else limits.silentPieceSeconds
	}

	private fun stall(backend: MediaBackend) {
		isHungry = false
		count = null
		val failure = EngineFailure(STALLED_CODE, httpStatus = 0, ReasonCode.NETWORK_UNREACHABLE)
		failure.part = Part.LINE
		failure.isFinal = true
		end(backend, failure)
		backend.stop()
	}
}
