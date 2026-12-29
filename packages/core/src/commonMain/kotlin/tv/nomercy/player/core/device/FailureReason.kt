// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

internal val SOUND_PARTS: List<Part> = listOf(Part.SOUND_DECODER, Part.SOUND_OUTPUT)

private val MEASURED_FAILURES: Set<ReasonCode> =
	setOf(ReasonCode.MEASURED_DECODE_ERROR, ReasonCode.MEASURED_BLACK_PICTURE, ReasonCode.MEASURED_NO_SOUND)

private val MISSING_CODECS: Set<ReasonCode> = setOf(ReasonCode.VIDEO_CODEC_MISSING, ReasonCode.SOUND_CODEC_MISSING)

private val COMBINATIONS: Set<ReasonCode> =
	setOf(ReasonCode.VIDEO_COMBINATION_UNSUPPORTED, ReasonCode.SOUND_COMBINATION_UNSUPPORTED)

/** A part of the device may be the cause. The other reasons are faults of the network, the server or the file. */
private val FAILURES_OF_A_PART: Set<ReasonCode> =
	MEASURED_FAILURES + MISSING_CODECS + COMBINATIONS +
		setOf(ReasonCode.DECODERS_IN_USE, ReasonCode.SCREEN_HDCP_MISSING, ReasonCode.UNEXPLAINED_ERROR)

/**
 * The part to blame when this source fails while it plays. A part that already said no is the reason;
 * without one the failure is. Null when no part of the device is to blame.
 */
internal fun JudgedSource.refusalAfter(failure: MeasuredFailure): SourceRefused? {
	if (failure.reason !in FAILURES_OF_A_PART) return null
	val told: SourceRefused? =
		when {
			// This error names the screen itself, so no other part explains it better.
			failure.reason == ReasonCode.SCREEN_HDCP_MISSING -> null
			failure.isSound -> soundRefusal()
			else -> pictureRefusal()
		}
	return told?.copy(atSeconds = failure.atSeconds) ?: measuredRefusal(failure)
}

/** An output that takes the sound untouched needs no decoder. */
private fun JudgedSource.soundRefusal(): SourceRefused? =
	if (isRefused(Part.SOUND_OUTPUT)) refusalIn(SOUND_PARTS) else null

private fun JudgedSource.measuredRefusal(failure: MeasuredFailure): SourceRefused? {
	val (usual: Part, measured: Verdict) = measuredVerdict(failure, source, source.sound.firstOrNull())
	val scope: RefusalScope? = (measured as? Verdict.Refused)?.let { refused -> scopeOf(failure.reason, refused.scope) }
	val proven: Part = if (failure.reason in MEASURED_FAILURES) partInDoubt(failure.isSound) ?: usual else usual
	// A decode error of a stream the engine did not name could be either decoder.
	val part: Part? =
		proven.takeUnless { failure.reason == ReasonCode.MEASURED_DECODE_ERROR && failure.isStreamUnknown }
	return scope?.let { found ->
		val verdict = Verdict.Refused(found, failure.reason, measured.proof)
		SourceRefused(source.id, part, verdict, failure.atSeconds)
	}
}

/** Null for a failure that nothing explains: that is no refusal. */
private fun scopeOf(
	reason: ReasonCode,
	combination: RefusalScope,
): RefusalScope? =
	when (reason) {
		in MISSING_CODECS -> RefusalScope.Codec
		ReasonCode.DECODERS_IN_USE ->
			RefusalScope.Property(PropertyName.FREE_DECODERS, factOf(1), factOf(0), isTemporary = true)
		ReasonCode.UNEXPLAINED_ERROR -> null
		else -> combination
	}

// A source that plays was read out of its container, so the container is never in doubt.
private fun JudgedSource.partInDoubt(isSound: Boolean): Part? =
	(if (isSound) SOUND_PARTS else PICTURE_PARTS - Part.CONTAINER)
		.firstOrNull { part -> isAnswer(part, AcceptedAnswer.NOT_KNOWN) }
