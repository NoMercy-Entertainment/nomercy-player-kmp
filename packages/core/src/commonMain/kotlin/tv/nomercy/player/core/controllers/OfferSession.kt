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
import tv.nomercy.player.core.device.PlaybackWishes
import tv.nomercy.player.core.device.ReasonCode
import tv.nomercy.player.core.device.SOUND_PARTS
import tv.nomercy.player.core.device.SourceAnswer
import tv.nomercy.player.core.device.SourceChooser
import tv.nomercy.player.core.device.SourceDecision
import tv.nomercy.player.core.device.SourceJudge
import tv.nomercy.player.core.device.SourceOffer
import tv.nomercy.player.core.device.SourceRefused
import tv.nomercy.player.core.device.SourceRequest
import tv.nomercy.player.core.device.SourceRequester
import tv.nomercy.player.core.device.SourceVersion
import tv.nomercy.player.core.device.Verdict
import tv.nomercy.player.core.device.measuredVerdict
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

private fun OfferAnswer.startOf(
	source: PlayableSource,
	url: String,
	atSeconds: Double,
): SourceStart {
	val variants: List<PlayableSource> =
		ranked.filter { it is SourceVersion && it.url == url && it.variantUri != null }
	return SourceStart(source, url, atSeconds, variants.ifEmpty { listOf(source) })
}

/** The sources of one item: which one plays, which ones failed, and which one is next. */
internal class OfferSession(
	private var offer: SourceOffer,
	private val device: OfferDevice,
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
	var firstReason: ReasonCode? = null
		private set

	/** Every verdict behind the last choice, by source. */
	fun verdicts(): Map<String, Map<Part, Verdict>> = answer().verdicts

	/** What does not play here, before anything was tried. */
	fun refused(): List<SourceRefused> {
		val answer: OfferAnswer = answer()
		val refusals: List<SourceRefused> =
			sources.filter { it !in answer.ranked }.mapNotNull { source ->
				val judged = JudgedSource(source, answer.verdicts.getValue(source.id))
				judged.pictureRefusal() ?: judged.refusalIn(SOUND_PARTS)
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
		val answer: OfferAnswer = answer()
		return (answer.decision as? SourceDecision.Play)?.version?.let { version ->
			answer.startOf(version, version.url, atSeconds)
		}
	}

	/** Why [failure] happened: the part to blame, or the stutter. Null when no part of the device is to blame. */
	fun reasonFor(failure: MeasuredFailure): Pair<Part, Verdict>? {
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
		(from as? SourceVersion)?.let { version -> device.memory?.add(version, failure) }
		if (failure.reason in PLAYS_ON) return nextBetterThan(from, failure.reason)
		failed += from.id
		targets.release()
		return startBest()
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
	private fun find(id: String): PlayableSource? = (sources + listOfNotNull(playing)).firstOrNull { it.id == id }

	private fun answer(): OfferAnswer =
		SourceChooser(device.host, device.wishes(), failures, device.memory).choose(usable, wantedSeconds, failed)

	private suspend fun nextBetterThan(
		from: PlayableSource,
		reason: ReasonCode,
	): SourceStart? {
		val isSilent: Boolean = reason == ReasonCode.MEASURED_NO_SOUND
		if (isSilent) failed += from.id else stuttered += from.id
		targets.leave()
		val start: SourceStart? = startBest(from)
		if (start == null) {
			targets.stay()
			// It plays on without sound, and it may still be the only picture.
			if (isSilent) failed -= from.id
		}
		return start
	}

	/** With [than] only a source that beats it starts. */
	private suspend fun startBest(than: PlayableSource? = null): SourceStart? {
		val answer: OfferAnswer = answer()
		if (than != null && !answer.isBestBetter(than, stuttered)) return null
		return when (val decision = answer.decision) {
			SourceDecision.NothingLeft -> null
			is SourceDecision.Play -> answer.startOf(decision.version, decision.version.url, wantedSeconds)
			is SourceDecision.Request -> request(decision.request, answer, than)
		}?.also { start -> playing = start.source }
	}

	private suspend fun request(
		request: SourceRequest,
		answer: OfferAnswer,
		than: PlayableSource?,
	): SourceStart? {
		val startSeconds: Double = wantedSeconds
		return when (val reply: SourceAnswer? = targets.ask(request.copy(startSeconds = startSeconds))) {
			null -> null
			is SourceAnswer.Refused -> {
				targetRefused(request.target.id, reply.offer)
				startBest(than)
			}
			is SourceAnswer.Ready -> {
				refusals = 0
				if (wantedSeconds != startSeconds) reply.seek(wantedSeconds)
				answer.startOf(request.target, reply.url, wantedSeconds)
			}
		}
	}

	private fun targetRefused(
		id: String,
		fresh: SourceOffer?,
	) {
		refusals += 1
		if (fresh == null) failed += id
		// An id only has a meaning inside its offer, so what failed in another one says nothing here.
		if (fresh != null && fresh.id != offer.id) {
			failures.clear()
			failed.clear()
			stuttered.clear()
		}
		offer = fresh ?: offer
		if (refusals >= REFUSALS_IN_A_ROW) offer = offer.copy(targets = emptyList())
	}
}
