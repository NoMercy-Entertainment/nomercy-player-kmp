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
import tv.nomercy.player.core.ports.STUCK_PICTURE_CODE
import tv.nomercy.player.core.ports.stuckPictureFailure

private const val TICK_MS = 1_000L

/** A browser's media element calls a line `stalled` after this long without data. */
private const val STALLED_AFTER_SECONDS = 3

/** An engine starts again below this, so one that waits with more holds all it needs. */
private const val ENOUGH_SECONDS = 10.0
private const val END_SECONDS = 1.0
internal const val STALLED_CODE = "core:network/stalled"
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

	val waiting: Boolean get() = isWaiting() && count?.isActive == true

	private var slowItem: String? = null
	private var isStalledTold: Boolean = false

	// As the web counts it: over all waits of an item, until the viewer pauses.
	private var slowSeconds: Int = 0
	private var slowCountItem: String? = null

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

	fun paused() {
		slowSeconds = 0
	}

	fun fed() {
		isStalledTold = false
		isHungry = false
		count?.cancel()
		count = null
	}

	private suspend fun countSilence(backend: MediaBackend) {
		val wait = Waited(ctx.loadedItemId, reached(backend))
		val picture = Standing(backend.currentTime())
		while (true) {
			delay(TICK_MS)
			if (!isWaiting()) return
			val holdsAll: Boolean = hasNothingToFetch(backend)
			wait.tick(ctx.loadedItemId, reached(backend), holdsAll)
			picture.tick(backend.currentTime(), holdsAll && ctx.playState == PlayState.PLAYING)
			if (wait.isFresh) countSlow()
			if (wait.silent == STALLED_AFTER_SECONDS) tellStalled()
			if (picture.seconds == ctx.recoveryLimits().slowLineSeconds) tellStanding()
			if (wait.silent >= limitSeconds(backend)) return stall(backend, silentLineFailure())
			if (picture.seconds >= ctx.recoveryLimits().silentPieceSeconds) return stall(backend, stuckPictureFailure())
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

	private fun countSlow() {
		if (slowCountItem != ctx.loadedItemId) slowSeconds = 0
		slowCountItem = ctx.loadedItemId
		if (++slowSeconds >= ctx.recoveryLimits().slowLineSeconds) tellSlow()
	}

	private fun tellSlow() {
		if (slowItem == ctx.loadedItemId) return
		slowItem = ctx.loadedItemId
		warn(SLOW_CODE, "the line is too slow for this source", ReasonCode.LINE_TOO_SLOW)
	}

	private fun tellStanding() {
		warn(STUCK_PICTURE_CODE, "the picture stands with its data already here", ReasonCode.SOURCE_CORRUPT)
	}

	private fun warn(
		code: String,
		message: String,
		reason: ReasonCode,
	) {
		val warning =
			PlayerErrorEvent(
				code = code,
				message = message,
				severity = Severity.WARNING,
				scope = ErrorScope.core(),
				reason = reason,
			)
		ctx.emit(CoreEvents.Warning, warning)
	}

	private fun limitSeconds(backend: MediaBackend): Int {
		val limits = ctx.recoveryLimits()
		return if (backend.isLineAway) limits.noLineSeconds else limits.silentPieceSeconds
	}

	private fun stall(
		backend: MediaBackend,
		failure: EngineFailure,
	) {
		isStalledTold = false
		isHungry = false
		count = null
		end(backend, failure)
		backend.stop()
	}
}

private fun reached(backend: MediaBackend): Double = maxOf(backend.buffered(), backend.currentTime())

private fun silentLineFailure(): EngineFailure {
	val failure = EngineFailure(STALLED_CODE, httpStatus = 0, ReasonCode.NETWORK_UNREACHABLE)
	failure.part = Part.LINE
	failure.isFinal = true
	return failure
}

// Nothing to ask for: enough is held, or the rest of the title is.
private fun hasNothingToFetch(backend: MediaBackend): Boolean {
	if (backend.isLineAway) return false
	val held: Double = backend.buffered()
	val length: Double = backend.duration()
	val holdsTheEnd: Boolean = length > 0.0 && held >= length - END_SECONDS
	return holdsTheEnd || held > backend.currentTime() + ENOUGH_SECONDS
}

// The seconds a playing picture has not moved while it had nothing to wait for.
private class Standing(
	private var at: Double,
) {
	var seconds: Int = 0
		private set

	fun tick(
		now: Double,
		shouldMove: Boolean,
	) {
		seconds = if (shouldMove && now == at) seconds + 1 else 0
		at = now
	}
}

// What one wait has seen, second by second. A new item starts it over.
private class Waited(
	private var item: String?,
	private var far: Double,
) {
	var silent: Int = 0
		private set

	/** Bytes came in this second or the one before. */
	var isFresh: Boolean = false
		private set
	private var hasArrived: Boolean = false

	fun tick(
		itemNow: String?,
		now: Double,
		isFull: Boolean,
	) {
		val isNewItem: Boolean = item != itemNow
		val arrivedBefore: Boolean = hasArrived
		hasArrived = !isNewItem && now > far
		isFresh = hasArrived || (!isNewItem && arrivedBefore)
		val isMoving: Boolean = hasArrived || isNewItem
		silent = if (isMoving || isFull) 0 else silent + 1
		far = now
		item = itemNow
	}
}
