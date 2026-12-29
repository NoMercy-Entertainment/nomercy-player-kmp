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
import tv.nomercy.player.core.errors.ErrorScope
import tv.nomercy.player.core.errors.Severity
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.PlayerErrorEvent
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.core.player.PlayerPhase
import tv.nomercy.player.core.ports.EngineFailure
import tv.nomercy.player.core.ports.MediaBackend

private const val TICK_MS = 1_000L

/** A browser's media element calls a line `stalled` after this long without data. */
private const val STALLED_AFTER_SECONDS = 3

/** An engine starts again below this, so one that waits with more holds all it needs. */
private const val ENOUGH_SECONDS = 10.0
private const val STALLED_CODE = "core:network/stalled"
private const val SLOW_CODE = "core:network/slow-line"

/**
 * Ends an item whose line brings nothing: file or playlist, finished or live. Only bytes that
 * arrive start the count again, so a new request or a failed one does not. A line that holds
 * playback up but still brings bytes is told once.
 */
internal class StallWatch(
	private val ctx: PlayerContext,
	private val scope: CoroutineScope,
	private val end: (MediaBackend, EngineFailure) -> Unit,
	private val quiet: () -> Unit,
) {
	private var count: Job? = null
	private var isHungry: Boolean = false
	private var slowItem: String? = null
	private var isStalledTold: Boolean = false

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

	/** The engine has said `stalled` itself, so this wait does not say it again. */
	fun engineSaidStalled() {
		isStalledTold = true
	}

	fun fed() {
		isStalledTold = false
		isHungry = false
		count?.cancel()
		count = null
	}

	private suspend fun countSilence(backend: MediaBackend) {
		val wait = Waited(ctx.loadedItemId, reached(backend))
		while (true) {
			delay(TICK_MS)
			if (!isWaiting()) return
			val isFull: Boolean = backend.buffered() > backend.currentTime() + ENOUGH_SECONDS
			wait.tick(ctx.loadedItemId, reached(backend), isFull)
			if (wait.hasArrived && wait.held >= ctx.recoveryLimits().slowLineSeconds) tellSlow()
			if (wait.silent == STALLED_AFTER_SECONDS) tellStalled()
			if (wait.silent >= limitSeconds(backend)) return stall(backend)
		}
	}

	private fun tellStalled() {
		if (isStalledTold) return
		isStalledTold = true
		quiet()
	}

	// A pause or a stop of the viewer is no stall.
	private fun isWaiting(): Boolean {
		val isHalted: Boolean = ctx.phase == PlayerPhase.PAUSED || ctx.playState == PlayState.STOPPED
		return isHungry && !isHalted
	}

	private fun tellSlow() {
		if (slowItem == ctx.loadedItemId) return
		slowItem = ctx.loadedItemId
		val warning =
			PlayerErrorEvent(
				code = SLOW_CODE,
				message = "the line is too slow for this source",
				severity = Severity.WARNING,
				scope = ErrorScope.core(),
				reason = ReasonCode.LINE_TOO_SLOW,
			)
		ctx.emit(CoreEvents.Warning, warning)
	}

	private fun reached(backend: MediaBackend): Double = maxOf(backend.buffered(), backend.currentTime())

	private fun limitSeconds(backend: MediaBackend): Int {
		val limits = ctx.recoveryLimits()
		return if (backend.isLineAway) limits.noLineSeconds else limits.silentPieceSeconds
	}

	private fun stall(backend: MediaBackend) {
		isStalledTold = false
		isHungry = false
		count = null
		val failure = EngineFailure(STALLED_CODE, httpStatus = 0, ReasonCode.NETWORK_UNREACHABLE)
		failure.part = Part.LINE
		failure.isFinal = true
		end(backend, failure)
		backend.stop()
	}
}

// What one wait has seen, second by second. A new item starts it over.
private class Waited(
	private var item: String?,
	private var far: Double,
) {
	var silent: Int = 0
		private set
	var held: Int = 0
		private set
	var hasArrived: Boolean = false
		private set

	fun tick(
		itemNow: String?,
		now: Double,
		isFull: Boolean,
	) {
		val isNewItem: Boolean = item != itemNow
		hasArrived = !isNewItem && now > far
		val isMoving: Boolean = hasArrived || isNewItem
		silent = if (isMoving || isFull) 0 else silent + 1
		held = if (isNewItem) 0 else held + 1
		far = now
		item = itemNow
	}
}
