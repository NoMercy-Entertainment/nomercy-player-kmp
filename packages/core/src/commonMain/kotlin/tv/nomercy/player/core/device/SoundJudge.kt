// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

/** The two answers for one sound track. It is heard when the output says yes, with or without a decoder. */
internal data class SoundVerdicts(
	val decoder: Verdict,
	val output: Verdict,
) {
	val isHeard: Boolean = output is Verdict.Accepted
}

/** Judges a sound track: does the device decode it, and does the output play or take it. */
internal class SoundJudge(
	private val host: SoundDecoderHost,
	private val output: SoundOutputFacts,
	private val wishes: PlaybackWishes,
) {
	fun judge(track: SoundFacts): SoundVerdicts {
		val decoder: Verdict = decoderVerdict(track)
		val untouched: Verdict = passthroughVerdict(track)
		val isTakenUntouched: Boolean = untouched.isAnswer(AcceptedAnswer.PLAYS_WELL)
		return when {
			isTakenUntouched || decoder is Verdict.Refused -> SoundVerdicts(decoder, untouched)
			else -> SoundVerdicts(decoder, decodedVerdict(track))
		}
	}

	private fun decoderVerdict(track: SoundFacts): Verdict {
		if (track.codec == SoundCodec.OTHER) return notKnown(ReasonCode.SYSTEM_NO_ANSWER)
		return when (val answer = host.decoders(track.codec)) {
			is HostAnswer.NotKnown -> notKnown(answer.reason, answer.proof)
			is HostAnswer.Known -> {
				val verdicts: List<Verdict> =
					answer.value.map { decoder ->
						if (decoder.takesEveryForm) {
							playsWell(ReasonCode.SYSTEM_SAYS_YES, answer.proof)
						} else {
							decoder.verdictFor(track, answer.proof)
						}
					}
				verdicts.firstOrNull { it.isAnswer(AcceptedAnswer.PLAYS_WELL) }
					?: verdicts.firstOrNull { it is Verdict.Accepted }
					?: verdicts.firstOrNull()
					?: Verdict.Refused(RefusalScope.Codec, ReasonCode.SOUND_CODEC_MISSING, answer.proof)
			}
		}
	}

	private fun SoundDecoderFacts.verdictFor(
		track: SoundFacts,
		proof: Proof,
	): Verdict {
		val checks: List<Verdict> =
			listOfNotNull(
				track.version?.let { version ->
					oneOf(versions, version, ReasonCode.SOUND_VERSION_UNSUPPORTED, PropertyName.VERSION)
				},
				track.channels.let { channels ->
					if (channels == null) {
						missingFact()
					} else {
						upTo(maxChannels, channels, ReasonCode.SOUND_CHANNELS_UNSUPPORTED, PropertyName.CHANNELS)
					}
				},
				track.sampleRateHz?.let { rate -> sampleRateVerdict(rate) },
				track.bitDepth?.let { depth ->
					upTo(maxBitDepth, depth, ReasonCode.SOUND_BIT_DEPTH_UNSUPPORTED, PropertyName.SOUND_BIT_DEPTH)
				},
			)
		return checks.firstOrNull { it is Verdict.Refused }
			?: checks.firstOrNull()
			?: playsWell(ReasonCode.SYSTEM_SAYS_SMOOTH, proof)
	}

	private fun SoundDecoderFacts.sampleRateVerdict(rate: Int): Verdict? =
		when (val rates = sampleRatesHz) {
			is HostAnswer.NotKnown -> rates.whenNotKnown()
			is HostAnswer.Known -> {
				val highest: Int = rates.value.maxOfOrNull(IntRange::last) ?: 0
				if (rates.value.any { range -> rate in range }) {
					null
				} else {
					refusedValue(
						ReasonCode.SOUND_SAMPLE_RATE_UNSUPPORTED,
						RefusalScope.Property(PropertyName.SAMPLE_RATE, factOf(rate), factOf(highest)),
						rates.proof,
					)
				}
			}
		}

	private fun passthroughVerdict(track: SoundFacts): Verdict =
		when (val formats = output.passthrough) {
			is HostAnswer.NotKnown -> notKnown(formats.reason, formats.proof)
			is HostAnswer.Known -> {
				val format: PassthroughFormat? = formats.value.firstOrNull { it.codec == track.codec }
				format?.verdictFor(track, formats.proof)
					?: refusedValue(
						ReasonCode.OUTPUT_PASSTHROUGH_UNSUPPORTED,
						RefusalScope.Property(
							PropertyName.PASSTHROUGH,
							factOf(track.codec.id),
							factOf(formats.value.map { it.codec.id }.namesOr(NONE)),
						),
						formats.proof,
					)
			}
		}

	private fun PassthroughFormat.verdictFor(
		track: SoundFacts,
		proof: Proof,
	): Verdict {
		val channels: Verdict? = track.channels?.let { count -> untouchedChannelsVerdict(track, count, proof) }
		val rate: Verdict? = track.sampleRateHz?.let { rate -> untouchedRateVerdict(rate) }
		val checks: List<Verdict> = listOfNotNull(channels, rate)
		return checks.firstOrNull { it is Verdict.Refused }
			?: checks.firstOrNull()
			?: playsWell(ReasonCode.OUTPUT_PASSTHROUGH, proof)
	}

	// The codec passes on and so does another count: only the two together do not.
	private fun PassthroughFormat.untouchedChannelsVerdict(
		track: SoundFacts,
		channels: Int,
		proof: Proof,
	): Verdict? =
		if (untouched.passesOn(track)) {
			upTo(maxChannels, channels, ReasonCode.OUTPUT_CHANNELS_UNSUPPORTED, PropertyName.CHANNELS)
		} else {
			val scope = RefusalScope.Combination(track.combinedValues())
			Verdict.Refused(scope, ReasonCode.SOUND_COMBINATION_UNSUPPORTED, proof)
		}

	private fun PassthroughFormat.untouchedRateVerdict(rate: Int): Verdict? =
		when (val rates = sampleRatesHz) {
			is HostAnswer.NotKnown -> rates.whenNotKnown()
			is HostAnswer.Known ->
				if (rate in rates.value) {
					null
				} else {
					refusedValue(
						ReasonCode.OUTPUT_SAMPLE_RATE_UNSUPPORTED,
						RefusalScope.Property(
							PropertyName.SAMPLE_RATE,
							factOf(rate),
							factOf(rates.value.maxOrNull() ?: 0),
						),
						rates.proof,
					)
				}
		}

	private val spatialChannels: Int = (output.spatialChannels as? HostAnswer.Known)?.value ?: 0

	private fun decodedVerdict(track: SoundFacts): Verdict {
		val rate: Int? = track.sampleRateHz
		val channels: HostAnswer<Int> = heardChannels()
		return when {
			track.channels == null -> missingFact()
			channels is HostAnswer.Known && track.channels > maxOf(channels.value, spatialChannels) ->
				plays(ReasonCode.OUTPUT_DOWNMIXED, channels.proof)
			rate == null -> playsWell(ReasonCode.OUTPUT_PLAYS, channels.proofOrNotKnown())
			else -> rateVerdict(track, rate)
		}
	}

	/** The smaller of what the output takes and what the sound is mixed to now. */
	private fun heardChannels(): HostAnswer<Int> =
		listOf(output.mixChannels, output.maxChannels)
			.filterIsInstance<HostAnswer.Known<Int>>()
			.minByOrNull { it.value } ?: output.maxChannels

	// A wish is no proof: before the output is asked the track only plays, it is not yet untouched.
	private fun rateVerdict(
		track: SoundFacts,
		rate: Int,
	): Verdict {
		val bitPerfect: HostAnswer<Set<Int>> = output.bitPerfectRatesHz
		val canBeUntouched: Boolean =
			bitPerfect is HostAnswer.Known && rate in bitPerfect.value && track.isSentUnmixed()
		return when {
			canBeUntouched && wishes.isBitPerfect ->
				playsWell(ReasonCode.OUTPUT_BIT_PERFECT, bitPerfect.proofOrNotKnown())
			canBeUntouched && wishes.wantsBitPerfect ->
				playsWell(ReasonCode.OUTPUT_PLAYS, bitPerfect.proofOrNotKnown())
			else -> mixedVerdict(rate)
		}
	}

	private fun SoundFacts.isSentUnmixed(): Boolean =
		PcmFormat(bitDepth ?: HIGH_RESOLUTION_DEPTH, sampleRateHz ?: 0, channels ?: 0).isCovered

	// The rate of the system mixer decides, not the rates the output could take.
	private fun mixedVerdict(rate: Int): Verdict {
		val mixer: HostAnswer<Int> = output.mixerRateHz
		return if (mixer is HostAnswer.Known && mixer.value != rate) {
			plays(ReasonCode.OUTPUT_RESAMPLED, mixer.proof)
		} else {
			playsWell(ReasonCode.OUTPUT_PLAYS, mixer.proofOrNotKnown())
		}
	}
}

/** The facts a measured silence names; the ones nobody knows are left out. */
internal fun SoundFacts.combinedValues(): Map<String, FactValue> =
	buildMap {
		put("codec", factOf(codec.id))
		version?.let { put(PropertyName.VERSION, factOf(it)) }
		channels?.let { put(PropertyName.CHANNELS, factOf(it)) }
		sampleRateHz?.let { put(PropertyName.SAMPLE_RATE, factOf(it)) }
	}

private fun HostAnswer<*>.proofOrNotKnown(): Proof = (this as? HostAnswer.Known)?.proof ?: Proof.NotKnown
