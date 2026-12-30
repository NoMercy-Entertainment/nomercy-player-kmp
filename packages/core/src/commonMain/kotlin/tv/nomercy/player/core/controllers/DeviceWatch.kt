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
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import tv.nomercy.player.core.device.DeviceHost
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.core.player.PlayerPhase
import tv.nomercy.player.core.ports.AudioOutputRouter

/** Changes that come together count as one: the device has to be quiet this long. */
private const val QUIET_MS = 1_000L

/** What the player itself decides about a change of its device. */
internal class DeviceRules(
	/** The least time between two moves to a better source. */
	val moveIntervalMs: () -> Long,
	/** May this player move now? True: the one that plays is a "no". */
	val moves: (isRefused: Boolean) -> Boolean,
	val changed: suspend () -> Unit,
	val checkOutput: suspend (Boolean) -> Unit,
)

/** Asks the device again when its screen, sound output or heat changes, and moves on in the offer. */
internal class DeviceWatch(
	private val ctx: PlayerContext,
	private val scope: CoroutineScope,
	private val rules: DeviceRules,
) {
	private var host: DeviceHost? = null
	private var listening: Job? = null
	private var router: AudioOutputRouter? = null
	private var review: Job? = null

	/** Runs for one interval after a move; a better source waits until it ends. */
	private var rest: Job? = null

	/** Listens to [next] in place of the host before it. Null stops listening. */
	fun watch(
		next: DeviceHost?,
		output: AudioOutputRouter? = null,
	) {
		if (next === host && output === router) return
		listening?.cancel()
		review?.cancel()
		host = next
		router = output
		val sources = listOfNotNull(next?.changes()?.map { false }, output?.changes()?.map { true })
		if (sources.isEmpty()) return
		listening =
			scope.launch {
				sources.merge().collect { outputsChanged ->
					rules.checkOutput(outputsChanged)
					reconsider()
				}
			}
	}

	fun reconsider() {
		review?.cancel()
		review = scope.launch { answer() }
	}

	fun stop() {
		watch(null)
		review?.cancel()
		rest?.cancel()
	}

	private suspend fun answer() {
		delay(QUIET_MS)
		rules.changed()
		var change: Pair<HeldOffer, DeviceMove> = movable() ?: return
		if (!change.second.isRefused && rest?.isActive == true) {
			rest?.join()
			change = movable() ?: return
		}
		ctx.nextSource?.follow(change.first, change.second)
		rest = scope.launch { delay(rules.moveIntervalMs()) }
	}

	/** Null: nothing plays from an offer, the source stays, or this player does not move now. */
	private fun movable(): Pair<HeldOffer, DeviceMove>? {
		val isHalted: Boolean = ctx.playState == PlayState.STOPPED || ctx.playState == PlayState.ERROR
		if (isHalted || ctx.phase == PlayerPhase.ENDED) return null
		val offer: HeldOffer? = ctx.offers?.held?.takeIf { it.start != null && !it.isOver }
		val move: DeviceMove? = offer?.session?.review()?.takeIf { rules.moves(it.isRefused) }
		return if (offer == null || move == null) null else offer to move
	}
}
