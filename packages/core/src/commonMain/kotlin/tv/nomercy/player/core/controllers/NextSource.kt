// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import tv.nomercy.player.core.device.MeasuredFailure
import tv.nomercy.player.core.device.Part
import tv.nomercy.player.core.device.PlayableSource
import tv.nomercy.player.core.device.PlaybackProof
import tv.nomercy.player.core.device.Proof
import tv.nomercy.player.core.device.ReasonCode
import tv.nomercy.player.core.device.SourceEvents
import tv.nomercy.player.core.device.SourceRefused
import tv.nomercy.player.core.device.Verdict
import tv.nomercy.player.core.device.notKnown
import tv.nomercy.player.core.errors.ErrorCode
import tv.nomercy.player.core.errors.ErrorScope
import tv.nomercy.player.core.errors.Severity
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.PlayerErrorEvent
import tv.nomercy.player.core.player.BufferState
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.core.player.PlayerPhase
import tv.nomercy.player.core.ports.EngineFailure
import tv.nomercy.player.core.ports.LoadOptions
import tv.nomercy.player.core.ports.QualityLevel
import tv.nomercy.player.core.ports.STUCK_PICTURE_CODE
import tv.nomercy.player.core.ports.factsContext
import kotlin.math.roundToLong

private const val MILLIS_PER_SECOND = 1_000.0

/** Another source has the same trouble, so the player stays. The same list as web. */
private val STAYING_REASONS: Set<ReasonCode> =
	setOf(
		ReasonCode.NETWORK_UNREACHABLE,
		ReasonCode.ACCESS_DENIED,
		ReasonCode.STOPPED_BY_USER,
		ReasonCode.ENGINE_FAILED,
	)

/** Another source may well have this trouble too, so one other source is tried, and no more. */
private val ONE_MORE_SOURCE_REASONS: Set<ReasonCode> = setOf(ReasonCode.SERVER_ERROR, ReasonCode.SOURCE_PROTECTED)

/** A failure the engine did not measure itself, with what it did say about the part. */
private fun unnamedMeasure(
	reason: ReasonCode,
	engine: EngineFailure?,
	atSeconds: Double,
): MeasuredFailure =
	MeasuredFailure(
		sourceId = "",
		reason,
		atSeconds,
		isSoundDecoder = engine?.part == Part.SOUND_DECODER,
		isFromStart = engine?.isFromStart == true,
		isStreamUnknown = engine?.part == null,
	)

/** Duplicate descriptors do not identify which version failed. */
internal fun List<PlayableSource>.pictureAt(level: QualityLevel): PlayableSource? =
	singleOrNull { it.video?.height == level.height && it.bitrate == level.bitrate }

private fun HeldOffer.identifyPicture(
	failure: MeasuredFailure,
	level: QualityLevel?,
): MeasuredFailure {
	if (failure.sourceId.isNotEmpty()) return failure
	val source = level?.let { start?.sources?.pictureAt(it) } ?: return failure
	return failure.copy(sourceId = source.id)
}

/** From the failure of one source until another one plays, or nothing is left. */
private class Move(
	val offer: HeldOffer,
	val viewer: ViewerChoice,
	/** What the engine reported, when it stopped. */
	val engine: EngineFailure?,
) {
	/** Read once, before the first load: an engine that loads stops first and says so. */
	var shouldPlay: Boolean? = null
}

/** The source after the one that failed. Not [isNamed]: every source the engine had open is left. */
internal suspend fun HeldOffer.after(
	failure: MeasuredFailure,
	isNamed: Boolean,
	ctx: PlayerContext,
): SourceStart? {
	val id: String = if (isNamed) failure.sourceId else session.playing?.id ?: return null
	val found: MeasuredFailure = failure.copy(sourceId = id)
	val because: Pair<Part?, Verdict>? = session.reasonFor(found)
	noteLeft(id, because?.second, failure)
	(because?.second as? Verdict.Refused)?.let { verdict ->
		ctx.emit(SourceEvents.Refused, SourceRefused(id, because.first, verdict, failure.atSeconds))
	}
	// The engine leaves a size that stutters by itself, so its playlist stays.
	val isKept: Boolean = isNamed || failure.reason == ReasonCode.MEASURED_DROPPED_FRAMES
	val suspects: List<PlayableSource> = if (isKept) emptyList() else start?.sources.orEmpty()
	val next: SourceStart? = session.next(found, suspects)
	if (next == null) left = null
	return next
}

/** A reason that refuses no part still says why a source that was on screen is left. */
private fun HeldOffer.noteLeft(
	id: String,
	refusal: Verdict?,
	failure: MeasuredFailure,
) {
	val unrefused: Verdict? = notKnown(failure.reason, Proof.Measured(failure.atSeconds)).takeIf { wasOnScreen }
	left = left ?: (refusal ?: unrefused)?.let { verdict -> id to verdict }
}

private fun warningOf(
	reason: ReasonCode,
	engine: EngineFailure?,
): PlayerErrorEvent {
	val word: String? = engine?.code
	val status: Int = engine?.httpStatus ?: 0
	val code: String = word?.takeIf { ErrorCode.parseOrNull(it) != null } ?: unnamedFailureCode(reason, status)
	return PlayerErrorEvent(
		code = code,
		message = "the source failed with ${reason.id}, so one other source is tried",
		severity = Severity.WARNING,
		scope = ErrorScope.core(),
		context = mapOf("reported" to word) + engine.factsContext(),
		reason = reason,
	)
}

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
		val offer: HeldOffer = held()?.takeIf { it.start != null } ?: return false
		val engine: EngineFailure? = reported as? EngineFailure
		val isNetworkWord: Boolean =
			engine?.reason == null && failureKindOf(reported?.toString()) == FailureKind.NETWORK
		val reason: ReasonCode = engine?.reason ?: ReasonCode.UNEXPLAINED_ERROR
		val isStaying: Boolean = isNetworkWord || reason in STAYING_REASONS
		if (isStaying || !takesOneMore(offer, reason, engine)) return false
		ctx.bufferState = BufferState.IDLE
		val measured = engine?.measured ?: unnamedMeasure(reason, engine, ctx.currentSeconds())
		val failure = if (engine?.code == STUCK_PICTURE_CODE) offer.identifyPicture(measured, player.quality()) else measured
		move(offer, failure, engine)
		return true
	}

	/** False: this item already had its one other source, so the error ends it. */
	private fun takesOneMore(
		offer: HeldOffer,
		reason: ReasonCode,
		engine: EngineFailure?,
	): Boolean {
		if (reason !in ONE_MORE_SOURCE_REASONS) return true
		if (offer.oneMore != null) return false
		val warning: PlayerErrorEvent = warningOf(reason, engine)
		offer.oneMore = warning
		ctx.emit(CoreEvents.Warning, warning)
		return true
	}

	/** The source plays on, but it stutters, is silent or shows nothing. */
	fun measured(failure: MeasuredFailure) {
		val offer: HeldOffer = held() ?: return
		// The viewer picked this quality and still sees it.
		val isWanted: Boolean = failure.reason == ReasonCode.MEASURED_DROPPED_FRAMES && player.hasPickedQuality
		if (!isWanted) move(offer, failure)
	}

	/** The source that plays came out, so nothing remembered speaks against its shape. */
	fun played(proof: PlaybackProof) {
		val offer: HeldOffer = held() ?: return
		scope.launch { offer.session.played(proof) }
	}

	/** The device changed, and another source of the offer fits it now. */
	fun follow(
		offer: HeldOffer,
		change: DeviceMove,
	) {
		val playing: SourceStart? = offer.start
		val move = Move(offer, offer.viewer ?: ViewerChoice(player), engine = null)
		scope.launch {
			turn.withLock {
				if (isPlaying(offer, playing) && !offer.isOver) goOn(move, change)
			}
		}
	}

	private suspend fun goOn(
		move: Move,
		change: DeviceMove,
	) {
		val offer: HeldOffer = move.offer
		val playing: SourceStart = offer.start ?: return
		val loads: Int = ctx.loadsRequested
		val atSeconds: Double = ctx.currentSeconds()
		val next: SourceStart = offer.session.moveOn(change, atSeconds) ?: return
		if (!isPlaying(offer, playing) || ctx.loadsRequested != loads) return
		val because: Verdict = change.because ?: notKnown(ReasonCode.UNEXPLAINED_ERROR, Proof.Measured(atSeconds))
		offer.left = offer.left ?: (change.from.source.id to because)
		change.refusal?.let { ctx.emit(SourceEvents.Refused, it.copy(atSeconds = atSeconds)) }
		start(move, next, secondsFor(next, atSeconds, playsOn = true))
	}

	/** A source that played on while the next one was made has moved; a seek in that time wins. */
	private fun secondsFor(
		next: SourceStart,
		askedAt: Double,
		playsOn: Boolean,
	): Double = if (playsOn && next.atSeconds == askedAt) ctx.currentSeconds() else next.atSeconds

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
		val move = Move(offer, offer.viewer ?: ViewerChoice(player), engine)
		scope.launch {
			turn.withLock {
				if (isPlaying(offer, failed) && !offer.isOver) leave(move, failure)
			}
		}
	}

	private fun isPlaying(
		offer: HeldOffer,
		start: SourceStart?,
	): Boolean = held() === offer && offer.start === start

	private suspend fun leave(
		move: Move,
		failure: MeasuredFailure,
	) {
		val offer: HeldOffer = move.offer
		val failed: SourceStart = offer.start ?: return
		val loads: Int = ctx.loadsRequested
		val isNamed: Boolean = failed.sources.any { source -> source.id == failure.sourceId }
		// The picked quality is no source of the offer that was open, so none of those failed.
		val isOwnPick: Boolean = !isNamed && player.hasPickedQuality
		val next: SourceStart? =
			if (isOwnPick) failed.copy(atSeconds = failure.atSeconds) else offer.after(failure, isNamed, ctx)
		val isStillWanted: Boolean = isPlaying(offer, failed) && ctx.loadsRequested == loads
		when {
			!isStillWanted -> Unit
			next != null -> start(move, next, secondsFor(next, failure.atSeconds, failure.reason in PLAYS_ON))
			failure.reason !in PLAYS_ON -> endWithoutSource(offer, move.engine)
		}
	}

	private suspend fun start(
		move: Move,
		next: SourceStart,
		seconds: Double,
	) {
		val offer: HeldOffer = move.offer
		if (player.hasPickedQuality) player.quality(null)
		offer.start = next
		offer.viewer = move.viewer
		val shouldPlay: Boolean = move.shouldPlay ?: (ctx.playState == PlayState.PLAYING)
		move.shouldPlay = shouldPlay
		val startMs: Long = (seconds * MILLIS_PER_SECOND).roundToLong()
		val options =
			LoadOptions(
				startPositionMs = startMs,
				autoplay = shouldPlay && ctx.phase != PlayerPhase.PAUSED,
				preferredAudioLanguage = move.viewer.soundLanguage,
				startFresh = startMs == 0L,
			)
		load(move, options)
	}

	private suspend fun load(
		move: Move,
		options: LoadOptions,
	) {
		val loadsBefore: Int = ctx.loadsRequested
		val isLoaded: Boolean =
			try {
				ctx.loadAgain(move.offer.item, options, LoadKind.NEXT_SOURCE)
			} catch (cause: CancellationException) {
				throw cause
			} catch (
				@Suppress("TooGenericExceptionCaught") _: Throwable,
			) {
				// One more is this load itself. After a newer one this item is no longer wanted.
				if (ctx.loadsRequested > loadsBefore + 1) return
				return leave(move, MeasuredFailure(sourceId = "", ReasonCode.UNEXPLAINED_ERROR, options.startSeconds))
			}
		if (!isLoaded) return
		move.offer.session.targets
			.left()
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
		val ending: PlayerErrorEvent =
			offer.oneMore?.copy(severity = Severity.ERROR)
				?: offer.nothingLeft().asEvent().copy(reason = ReasonCode.NOTHING_LEFT)
		ctx.failCurrent(ending, engine)
	}
}

private fun PlayerContext.currentSeconds(): Double = (backend?.currentTime() ?: 0.0).coerceAtLeast(0.0)
