// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import tv.nomercy.player.core.device.MeasuredFailure
import tv.nomercy.player.core.device.Part
import tv.nomercy.player.core.device.PlayableSource
import tv.nomercy.player.core.device.ReasonCode
import tv.nomercy.player.core.device.SourceEvents
import tv.nomercy.player.core.device.SourceRefused
import tv.nomercy.player.core.device.Verdict
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.player.BufferState
import tv.nomercy.player.core.ports.EngineFailure
import tv.nomercy.player.core.ports.LoadOptions
import kotlin.math.roundToLong

private const val MILLIS_PER_SECOND = 1_000.0

/** Another source has the same trouble, so the player stays. The same list as web. */
private val STAYING_REASONS: Set<ReasonCode> =
	setOf(
		ReasonCode.NETWORK_UNREACHABLE,
		ReasonCode.ACCESS_DENIED,
		ReasonCode.SERVER_ERROR,
		ReasonCode.SOURCE_PROTECTED,
		ReasonCode.STOPPED_BY_USER,
		ReasonCode.ENGINE_FAILED,
	)

/** Goes on in the next source of the offer when the one that plays fails, stutters or is silent. */
internal class NextSource(
	private val ctx: PlayerContext,
	private val scope: CoroutineScope,
	private val player: ComposedPlayer,
	private val held: () -> HeldOffer?,
) {
	/** One move at a time: a failure that waited for one finds another source playing. */
	private val turn = Mutex()

	/** False: no offer, or another source has the same trouble. */
	fun takeOver(reported: Any?): Boolean {
		val offer: HeldOffer = held() ?: return false
		val engine: EngineFailure? = reported as? EngineFailure
		val isNetworkWord: Boolean =
			engine?.reason == null && failureKindOf(reported?.toString()) == FailureKind.NETWORK
		val reason: ReasonCode = engine?.reason ?: ReasonCode.UNEXPLAINED_ERROR
		val isStaying: Boolean = isNetworkWord || reason in STAYING_REASONS
		if (isStaying || offer.start == null) return false
		ctx.bufferState = BufferState.IDLE
		move(offer, engine?.measured ?: MeasuredFailure(sourceId = "", reason, currentSeconds()), engine)
		return true
	}

	/** The source plays on, but it stutters, is silent or shows nothing. */
	fun measured(failure: MeasuredFailure) {
		val offer: HeldOffer = held() ?: return
		// The viewer picked this quality and still sees it.
		val isWanted: Boolean = failure.reason == ReasonCode.MEASURED_DROPPED_FRAMES && player.hasPickedQuality
		if (!isWanted) move(offer, failure)
	}

	/** The next source knows its tracks, so it gets the ones of the viewer. */
	fun ready() {
		val offer: HeldOffer = held() ?: return
		val viewer: ViewerChoice = offer.viewer ?: return
		offer.viewer = null
		scope.launch { viewer.putBack() }
	}

	private fun move(
		offer: HeldOffer,
		failure: MeasuredFailure,
		engine: EngineFailure? = null,
	) {
		val failed: SourceStart? = offer.start
		val viewer: ViewerChoice = offer.viewer ?: ViewerChoice(player)
		scope.launch {
			turn.withLock {
				if (isPlaying(offer, failed) && !offer.isOver) leave(offer, failure, engine, viewer)
			}
		}
	}

	private fun isPlaying(
		offer: HeldOffer,
		start: SourceStart?,
	): Boolean = held() === offer && offer.start === start

	private suspend fun leave(
		offer: HeldOffer,
		failure: MeasuredFailure,
		engine: EngineFailure?,
		viewer: ViewerChoice,
	) {
		val failed: SourceStart = offer.start ?: return
		val loads: Int = ctx.loadsRequested
		val isNamed: Boolean = failed.sources.any { source -> source.id == failure.sourceId }
		// The picked quality is no source of the offer that was open, so none of those failed.
		val isOwnPick: Boolean = !isNamed && player.hasPickedQuality
		val next: SourceStart? =
			if (isOwnPick) failed.copy(atSeconds = failure.atSeconds) else offer.after(failure, isNamed)
		val isStillWanted: Boolean = isPlaying(offer, failed) && ctx.loadsRequested == loads
		when {
			!isStillWanted -> Unit
			next != null -> start(offer, next, failure, viewer)
			failure.reason !in PLAYS_ON -> endWithoutSource(offer, engine)
		}
	}

	private suspend fun HeldOffer.after(
		failure: MeasuredFailure,
		isNamed: Boolean,
	): SourceStart? {
		val id: String = if (isNamed) failure.sourceId else session.playing?.id ?: return null
		val found: MeasuredFailure = failure.copy(sourceId = id)
		val because: Pair<Part, Verdict>? = session.reasonFor(found)
		left = left ?: because?.let { (_, verdict) -> id to verdict }
		(because?.second as? Verdict.Refused)?.let { verdict ->
			ctx.emit(SourceEvents.Refused, SourceRefused(id, because.first, verdict, failure.atSeconds))
		}
		val suspects: List<PlayableSource> = if (isNamed) emptyList() else start?.sources.orEmpty()
		val next: SourceStart? = session.next(found, suspects)
		if (next == null) left = null
		return next
	}

	private suspend fun start(
		offer: HeldOffer,
		next: SourceStart,
		failure: MeasuredFailure,
		viewer: ViewerChoice,
	) {
		// The old source played on while the next one was made.
		val isPlayingOn: Boolean = failure.reason in PLAYS_ON && next.atSeconds == failure.atSeconds
		val seconds: Double = if (isPlayingOn) currentSeconds() else next.atSeconds
		if (player.hasPickedQuality) player.quality(null)
		offer.start = next
		offer.viewer = viewer
		val startMs: Long = (seconds * MILLIS_PER_SECOND).roundToLong()
		val options =
			LoadOptions(startPositionMs = startMs, preferredAudioLanguage = viewer.soundLanguage, startFresh = startMs == 0L)
		if (!ctx.loadAgain(offer.item, options)) return
		offer.session.targets.left()
		ctx.offers?.loaded()
	}

	private suspend fun endWithoutSource(
		offer: HeldOffer,
		engine: EngineFailure?,
	) {
		offer.isOver = true
		val isServerAnswer: Boolean = engine != null && engine.httpStatus != 0
		// next() has its own answer to an item that is not on the server.
		if (isServerAnswer && ctx.loadFailureHandler?.invoke(engine) == true) return
		ctx.emit(CoreEvents.Error, offer.nothingLeft().asEvent().copy(reason = ReasonCode.NOTHING_LEFT))
	}

	private fun currentSeconds(): Double = (ctx.backend?.currentTime() ?: 0.0).coerceAtLeast(0.0)
}
