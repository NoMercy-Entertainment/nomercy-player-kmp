// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import tv.nomercy.player.core.device.DeviceHost
import tv.nomercy.player.core.device.JudgedSource
import tv.nomercy.player.core.device.MeasuredFailure
import tv.nomercy.player.core.device.MeasuredMemory
import tv.nomercy.player.core.device.OfferAnswer
import tv.nomercy.player.core.device.Part
import tv.nomercy.player.core.device.PlayableSource
import tv.nomercy.player.core.device.PlaybackProof
import tv.nomercy.player.core.device.PlaybackWishes
import tv.nomercy.player.core.device.ReasonCode
import tv.nomercy.player.core.device.SOUND_PARTS
import tv.nomercy.player.core.device.SourceAnswer
import tv.nomercy.player.core.device.SourceChooser
import tv.nomercy.player.core.device.SourceDecision
import tv.nomercy.player.core.device.SourceJudge
import tv.nomercy.player.core.device.SourceOffer
import tv.nomercy.player.core.device.SourceOrder
import tv.nomercy.player.core.device.SourceRefused
import tv.nomercy.player.core.device.SourceRequest
import tv.nomercy.player.core.device.SourceRequester
import tv.nomercy.player.core.device.SourceVersion
import tv.nomercy.player.core.device.Verdict
import tv.nomercy.player.core.device.measuredVerdict
import tv.nomercy.player.core.device.on
import tv.nomercy.player.core.device.pictureRefusal
import tv.nomercy.player.core.device.refusalAfter
import tv.nomercy.player.core.device.refusalIn

/** After this many refusals in a row the server makes nothing for this item. */
private const val REFUSALS_IN_A_ROW = 2

/** The picture plays on, so only a better source is worth a move. */
internal val PLAYS_ON: Set<ReasonCode> = setOf(ReasonCode.MEASURED_DROPPED_FRAMES, ReasonCode.MEASURED_NO_SOUND)

/** What the engine has to load. */
internal data class SourceStart(
	val source: PlayableSource,
	val url: String,
	val atSeconds: Double,
	/** Everything the url may play; the variants of one playlist are more than one. */
	val sources: List<PlayableSource>,
	/** The server makes this one as it plays, because it was asked for. */
	val isMadeNow: Boolean = false,
)

/** What a session asks before every step, because the screen, the output and the line change. */
internal class OfferDevice(
	val host: DeviceHost,
	/** Null when the platform has no name to measure under. */
	val memory: MeasuredMemory? = null,
	val wishes: () -> PlaybackWishes = { PlaybackWishes() },
)

/** Whether the first choice is worth leaving [than], which still gives a picture. */
private fun OfferAnswer.isBestBetter(
	than: PlayableSource,
	stuttered: Set<String>,
): Boolean {
	val best: PlayableSource = ranked.firstOrNull() ?: return false
	val isSamePlaylist: Boolean = best is SourceVersion && than is SourceVersion && best.url == than.url
	// Inside one playlist the engine steps by itself, but it never leaves a silent version; that one is not ranked.
	val isEngineStep: Boolean = isSamePlaylist && than in ranked
	val isTried: Boolean = best.id == than.id || best.id in stuttered
	return !isEngineStep && !isTried && !JudgedSource(best, verdicts.getValue(best.id)).isSilent
}

/** What a change of the device asks for: [from] plays, and another source may fit better now. */
internal data class DeviceMove(
	val from: JudgedSource,
) {
	/** The one that plays is a "no" for this moment or this output. */
	val isRefused: Boolean = !SourceOrder.canBeTried(from) || from.isSilent || from.isTooHeavyNow

	/** The part that says no. Null: nothing says no, or only the heat or the battery holds it back. */
	val refusal: SourceRefused? = if (isRefused) from.pictureRefusal() ?: from.refusalIn(SOUND_PARTS) else null

	/** Why the player leaves [from], for the event that names the switch. */
	val because: Verdict? = refusal?.verdict ?: from.verdicts[Part.VIDEO_DECODER]?.takeIf { from.isTooHeavyNow }
}

/** Whether the first choice is worth leaving the one that plays, after the device changed. */
private fun OfferAnswer.isWorthIt(
	move: DeviceMove,
	stuttered: Set<String>,
): Boolean {
	val best: PlayableSource = ranked.firstOrNull() ?: return false
	val judged = JudgedSource(best, verdicts.getValue(best.id))
	if (best.id == move.from.source.id || !SourceOrder.beats(judged, move.from)) return false
	val hasStuttered: Boolean = judged.verdicts[Part.VIDEO_DECODER]?.reason == ReasonCode.MEASURED_DROPPED_FRAMES
	// A "no" takes what is left; only a better version has to be one that did not fail here before.
	return move.isRefused || (!hasStuttered && isBestBetter(move.from.source, stuttered))
}

private fun OfferAnswer.startOf(
	source: PlayableSource,
	url: String,
	atSeconds: Double,
): SourceStart {
	val variants: List<PlayableSource> =
		ranked.filter { it is SourceVersion && it.url == url && it.variantUri != null }
	return SourceStart(source, url, atSeconds, variants.ifEmpty { listOf(source) })
}

private fun answered(verdicts: Map<Part, Verdict>?): String =
	verdicts.orEmpty().entries.joinToString { "${it.key.id}=${it.value.reason.id}" }

/** The version that plays came out, so the device is not to blame for its shape. */
internal suspend fun OfferSession.played(proof: PlaybackProof) {
	(playing as? SourceVersion)?.let { version -> device.memory?.played(version, proof) }
}

/** The sources of one item: which one plays, which ones failed, and which one is next. */
internal class OfferSession(
	private var offer: SourceOffer,
	val device: OfferDevice,
	requester: SourceRequester? = null,
	/** The app could not let go of a source that it made. */
	onReleaseFailed: (Throwable) -> Unit = {},
) {
	val targets = RequestedTargets(requester, onReleaseFailed)
	private val failures: MutableList<MeasuredFailure> = mutableListOf()

	/** Ids that are not tried again. */
	private val failed: MutableSet<String> = mutableSetOf()
	private val stuttered: MutableSet<String> = mutableSetOf()
	private var refusals: Int = 0
	private var wantedSeconds: Double = 0.0

	var playing: PlayableSource? = null
		private set

	/** Why the first source that was refused or failed did not play. */
	private var firstReason: ReasonCode? = null

	/** The server's "no" to the last target, until a target plays. */
	private var serverReason: ReasonCode? = null

	/** Why nothing plays: while the server can make another version, its "no" is what stops the viewer. */
	val because: ReasonCode? get() = serverReason ?: firstReason

	/** Every verdict behind the last choice, by source. */
	val verdicts: Map<String, Map<Part, Verdict>> get() = judged.verdicts

	/** What does not play here, before anything was tried. */
	fun refused(): List<SourceRefused> {
		val answer: OfferAnswer = judged
		val refusals: List<SourceRefused> =
			sources.filter { it !in answer.ranked }.mapNotNull { source ->
				val left = JudgedSource(source, answer.verdicts.getValue(source.id))
				left.pictureRefusal() ?: left.refusalIn(SOUND_PARTS)
			}
		firstReason = firstReason ?: refusals.firstOrNull()?.verdict?.reason
		return refusals
	}

	/** The best source, or null when this device plays none of them. */
	suspend fun open(atSeconds: Double): SourceStart? {
		wantedSeconds = atSeconds
		return startBest()
	}

	/** The version [open] would start, without starting it. Null when a server has to make the source. */
	fun versionFor(atSeconds: Double): SourceStart? {
		val answer: OfferAnswer = judged
		return (answer.decision as? SourceDecision.Play)?.version?.let { version ->
			answer.startOf(version, version.url, atSeconds)
		}
	}

	/** Why [failure] happened: the part to blame, or the stutter. Null when no part of the device is to blame. */
	fun reasonFor(failure: MeasuredFailure): Pair<Part?, Verdict>? {
		val source: PlayableSource = find(failure.sourceId) ?: return null
		if (failure.reason == ReasonCode.MEASURED_DROPPED_FRAMES) {
			return measuredVerdict(failure, source, source.sound.firstOrNull())
		}
		val judged = JudgedSource(source, SourceJudge(device.host, device.wishes()).judge(source))
		return judged.refusalAfter(failure)?.let { refusal -> refusal.part to refusal.verdict }
	}

	/** The source after the one that failed, or null: nothing is left, or nothing is better than playing on. */
	suspend fun next(
		failure: MeasuredFailure,
		/** One of these failed and the engine cannot tell which, so none is tried again. */
		suspects: List<PlayableSource> = emptyList(),
	): SourceStart? {
		val from: PlayableSource = find(failure.sourceId) ?: return null
		failed += suspects.map { source -> source.id }
		wantedSeconds = failure.atSeconds
		if (failure.reason != ReasonCode.MEASURED_DROPPED_FRAMES) firstReason = firstReason ?: failure.reason
		if (reasonFor(failure) != null) failures += failure
		(from as? SourceVersion)?.let { version ->
			device.memory?.add(version, failure.on(device.host), answered(verdicts[version.id]))
		}
		if (failure.reason in PLAYS_ON) return nextBetterThan(from, failure.reason)
		failed += from.id
		targets.release()
		return startBest()
	}

	/** Judges the offer again with what the device says now. Null: the source that plays stays. */
	fun review(): DeviceMove? {
		val from: PlayableSource = playing ?: return null
		val judge = SourceJudge(device.host, device.wishes(), failures, device.memory)
		val move = DeviceMove(JudgedSource(from, judge.judge(from)))
		return move.takeIf { judged.isWorthIt(move, stuttered) }
	}

	/** The source [move] leads to. It is no failure, so nothing is written down about the one that plays. */
	suspend fun moveOn(
		move: DeviceMove,
		atSeconds: Double,
	): SourceStart? {
		wantedSeconds = atSeconds
		targets.leave()
		val start: SourceStart? = startBest { isWorthIt(move, stuttered) }
		if (start == null) targets.stay()
		return start
	}

	/** The engine moved inside its playlist by itself. */
	fun nowPlaying(id: String) {
		playing = find(id) ?: playing
	}

	/** The last seek wins, also while the next source is still on its way. */
	suspend fun seek(seconds: Double) {
		wantedSeconds = seconds
		targets.seek(seconds)
	}

	private val usable: SourceOffer get() = if (targets.canAsk) offer else offer.copy(targets = emptyList())

	private val sources: List<PlayableSource> get() = usable.run { versions + targets }

	/** A fresh offer may no longer hold the source that plays. */
	fun find(id: String): PlayableSource? = (sources + listOfNotNull(playing)).firstOrNull { it.id == id }

	/** The offer, judged with what the device says now. */
	private val judged: OfferAnswer
		get() = SourceChooser(device.host, device.wishes(), failures, device.memory).choose(usable, wantedSeconds, failed)

	private suspend fun nextBetterThan(
		from: PlayableSource,
		reason: ReasonCode,
	): SourceStart? {
		val isSilent: Boolean = reason == ReasonCode.MEASURED_NO_SOUND
		if (isSilent) failed += from.id else stuttered += from.id
		targets.leave()
		val start: SourceStart? = startBest { isBestBetter(from, stuttered) }
		if (start == null) {
			targets.stay()
			// It plays on without sound, and it may still be the only picture.
			if (isSilent) failed -= from.id
		}
		return start
	}

	/** Starts the first choice, when [isWorthIt] says so; a server that refuses a target asks again. */
	private suspend fun startBest(isWorthIt: OfferAnswer.() -> Boolean = { true }): SourceStart? {
		val answer: OfferAnswer = judged
		if (!answer.isWorthIt()) return null
		return when (val decision = answer.decision) {
			SourceDecision.NothingLeft -> null
			is SourceDecision.Play -> answer.startOf(decision.version, decision.version.url, wantedSeconds)
			is SourceDecision.Request -> request(decision.request, answer, isWorthIt)
		}?.also { start -> playing = start.source }
	}

	private suspend fun request(
		request: SourceRequest,
		answer: OfferAnswer,
		isWorthIt: OfferAnswer.() -> Boolean,
	): SourceStart? {
		val startSeconds: Double = wantedSeconds
		return when (val reply: SourceAnswer? = targets.ask(request.copy(startSeconds = startSeconds))) {
			null -> null
			is SourceAnswer.Refused -> {
				targetRefused(request.target.id, reply)
				startBest(isWorthIt)
			}
			is SourceAnswer.Ready -> {
				refusals = 0
				serverReason = null
				if (wantedSeconds != startSeconds) reply.seek(wantedSeconds)
				answer.startOf(request.target, reply.url, wantedSeconds).copy(isMadeNow = true)
			}
		}
	}

	private fun targetRefused(
		id: String,
		refusal: SourceAnswer.Refused,
	) {
		val fresh: SourceOffer? = refusal.offer
		// A stale offer is asked for again, so it is no "no".
		if (refusal.reason != ReasonCode.OFFER_STALE) serverReason = refusal.reason
		refusals += 1
		if (fresh == null) {
			failed += id
		} else {
			val repeated = fresh.repeatedFailures(offer, failed)
			if (fresh.id != offer.id) {
				failures.clear()
				failed.clear()
				stuttered.clear()
			}
			failed += repeated
			offer = fresh
		}
		if (refusals >= REFUSALS_IN_A_ROW) offer = offer.copy(targets = emptyList())
	}
}

private fun SourceOffer.repeatedFailures(
	previous: SourceOffer,
	failed: Set<String>,
): List<String> {
	val unavailable = previous.versions.filter { it.id in failed }
	return versions.filter { version -> unavailable.any { it.sameFileAs(version) } }.map { it.id }
}

private fun SourceVersion.sameFileAs(other: SourceVersion): Boolean {
	if (variantUri != other.variantUri) return false
	return url == other.url || (!fileId.isNullOrBlank() && fileId == other.fileId)
}
