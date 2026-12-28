// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

/** What the player does with an offer. */
public sealed interface SourceDecision {
	/** Plays a version that exists. No call to the server. */
	public data class Play(
		val version: SourceVersion,
		val startSeconds: Double,
	) : SourceDecision

	/** Asks the app for a source the server makes. */
	public data class Request(
		val request: SourceRequest,
	) : SourceDecision

	/** Every version and target was refused; the verdicts say why. */
	public data object NothingLeft : SourceDecision
}

/** The answer to one offer: what may play, best first, and every verdict behind it. */
public data class OfferAnswer(
	val ranked: List<PlayableSource>,
	val verdicts: Map<String, Map<Part, Verdict>>,
	val decision: SourceDecision,
)

/** Ranks an offer for this device and picks the first one that plays. */
public class SourceChooser(
	host: DeviceHost,
	private val wishes: PlaybackWishes = PlaybackWishes(),
	private val failures: List<MeasuredFailure> = emptyList(),
	/** What earlier playback showed. Left out, only the device is asked. */
	memory: MeasuredMemory? = null,
) {
	private val judge = SourceJudge(host, wishes, failures, memory)

	public fun choose(
		offer: SourceOffer,
		startSeconds: Double = 0.0,
		/** Ids that are not tried again. They keep their verdicts. */
		without: Set<String> = emptySet(),
	): OfferAnswer {
		val sources: List<PlayableSource> = offer.versions + offer.targets
		val judged: List<JudgedSource> = sources.map { source -> JudgedSource(source, judge.judge(source)) }
		val boxHeight: Int = wishes.boxHeight ?: offer.versions.maxOfOrNull { it.video?.height ?: 0 } ?: 0
		val order = SourceOrder(boxHeight, wishes.videoCodecOrder)
		val ranked: List<JudgedSource> = order.rank(judged.filter { it.source.id !in without })
		return OfferAnswer(
			ranked = ranked.map(JudgedSource::source),
			verdicts = judged.associate { it.source.id to it.verdicts },
			decision =
				when (val best = ranked.firstOrNull()?.source) {
					null -> SourceDecision.NothingLeft
					is SourceVersion -> SourceDecision.Play(best, failures.lastOrNull()?.atSeconds ?: startSeconds)
					is RequestableSource -> {
						val because: RefusedBecause? =
							order
								.bestPicture(judged.filter { it.source is SourceVersion })
								?.verdicts
								?.firstHindrance()
						val start: Double = failures.lastOrNull()?.atSeconds ?: startSeconds
						SourceDecision.Request(SourceRequest(offer.id, best, start, because))
					}
				},
		)
	}
}

/** The first part that keeps a version from playing well; for sound the decoder, unless the output is held back now. */
private fun Map<Part, Verdict>.firstHindrance(): RefusedBecause? {
	val soundOutput: Verdict.Refused? = get(Part.SOUND_OUTPUT) as? Verdict.Refused
	val outputScope: RefusalScope.Property? = soundOutput?.scope as? RefusalScope.Property
	val isDecoderMissed: Boolean = soundOutput != null && outputScope?.isTemporary != true
	val isDecoderToBlame: Boolean = isDecoderMissed || hasStoppedSoundDecoder()
	val part: Part? =
		Part.entries.firstOrNull { part ->
			val verdict: Verdict? = get(part)
			when (part) {
				Part.SOUND_DECODER -> verdict is Verdict.Refused && isDecoderToBlame
				Part.VIDEO_DECODER -> verdict is Verdict.Refused || verdict?.isAnswer(AcceptedAnswer.PLAYS) == true
				else -> verdict is Verdict.Refused
			}
		}
	return part?.let { hindered ->
		get(hindered)?.let { verdict ->
			val scope: RefusalScope? = (verdict as? Verdict.Refused)?.scope
			RefusedBecause(hindered, verdict.reason, (scope as? RefusalScope.Property)?.property)
		}
	}
}
