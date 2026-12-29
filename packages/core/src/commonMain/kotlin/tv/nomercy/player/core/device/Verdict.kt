// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

/** Where playback can break, with web's words. The order of the source parts is the order a refusal is explained. */
public enum class Part(
	public val id: String,
) {
	CONTAINER("container"),
	VIDEO_DECODER("video_decoder"),
	SCREEN("screen"),
	SOUND_DECODER("sound_decoder"),
	SOUND_OUTPUT("sound_output"),
	LINE("line"),
	SERVER("server"),
	ENGINE("engine"),
}

/** Every part an error can name, in web's order. */
public val ERROR_PARTS: List<Part> = Part.entries

/** The parts of a source, which are the ones a verdict can be about. */
public val SOURCE_PARTS: List<Part> = Part.entries - setOf(Part.SERVER, Part.ENGINE)

/** A verdict per part of one source. A part that the source does not have is left out. */
public typealias Verdicts = Map<Part, Verdict>

/** A verdict per name. A name without an answer is left out. */
public typealias NamedVerdicts = Map<String, Verdict>

public enum class AcceptedAnswer(
	public val id: String,
) {
	PLAYS_WELL("plays_well"),
	PLAYS("plays"),

	/** Nobody can tell, so it is tried. Never a yes. */
	NOT_KNOWN("not_known"),
}

/** A value of the source or a limit of the device, as it is: 23.976, 10, "hdr10". */
public sealed interface FactValue {
	public data class Text(
		val text: String,
	) : FactValue

	public data class Number(
		val number: Double,
	) : FactValue

	public data class Flag(
		val isSet: Boolean,
	) : FactValue
}

internal fun factOf(text: String): FactValue = FactValue.Text(text)

internal fun factOf(number: Number): FactValue = FactValue.Number(number.toDouble())

/** What exactly was refused: the codec itself, one value of it, or values that only fail together. */
public sealed interface RefusalScope {
	public data object Codec : RefusalScope

	public data class Property(
		val property: String,
		/** Null here and in [device] when an error named the property and gave no value. */
		val source: FactValue?,
		val device: FactValue?,
		/** True for a restriction that comes and goes; such an answer is never remembered. */
		val isTemporary: Boolean = false,
	) : RefusalScope

	public data class Combination(
		val values: Map<String, FactValue>,
	) : RefusalScope
}

/** Where an answer comes from. */
public sealed interface Proof {
	public data class Asked(
		val question: String,
		val reply: String,
	) : Proof

	public data class Measured(
		val atSeconds: Double,
	) : Proof

	public data object NotKnown : Proof
}

/** The answer for one part of one version. */
public sealed interface Verdict {
	public val reason: ReasonCode
	public val proof: Proof

	public data class Accepted(
		val answer: AcceptedAnswer,
		override val reason: ReasonCode,
		override val proof: Proof,
	) : Verdict

	public data class Refused(
		val scope: RefusalScope,
		override val reason: ReasonCode,
		override val proof: Proof,
	) : Verdict
}

internal fun playsWell(
	reason: ReasonCode,
	proof: Proof,
): Verdict = Verdict.Accepted(AcceptedAnswer.PLAYS_WELL, reason, proof)

internal fun plays(
	reason: ReasonCode,
	proof: Proof,
): Verdict = Verdict.Accepted(AcceptedAnswer.PLAYS, reason, proof)

internal fun notKnown(
	reason: ReasonCode,
	proof: Proof = Proof.NotKnown,
): Verdict = Verdict.Accepted(AcceptedAnswer.NOT_KNOWN, reason, proof)

internal fun Verdict.isAnswer(answer: AcceptedAnswer): Boolean = this is Verdict.Accepted && this.answer == answer
