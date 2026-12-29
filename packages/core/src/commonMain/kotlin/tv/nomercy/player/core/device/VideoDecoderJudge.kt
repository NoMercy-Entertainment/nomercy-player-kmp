// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

/** A host whose answer about a decoder depends on the picture, not on the codec alone. */
internal interface PictureDecoderHost : VideoDecoderHost {
	fun decoders(video: VideoFacts): HostAnswer<List<VideoDecoderFacts>>
}

/** Judges a picture against every decoder of its codec, and keeps the best answer. */
internal class VideoDecoderJudge(
	private val host: VideoDecoderHost,
	private val needsDecoderChip: Boolean,
) {
	fun judge(video: VideoFacts): Verdict {
		if (video.codec == VideoCodec.OTHER) return notKnown(ReasonCode.SYSTEM_NO_ANSWER)
		val answered: HostAnswer<List<VideoDecoderFacts>> =
			(host as? PictureDecoderHost)?.decoders(video) ?: host.decoders(video.codec)
		return when (val answer = answered) {
			is HostAnswer.NotKnown -> notKnown(answer.reason, answer.proof)
			is HostAnswer.Known ->
				answer.value
					.map { decoder -> DecoderCheck(decoder, video, needsDecoderChip) }
					.minWithOrNull(compareBy(DecoderCheck::rank, { check -> -check.passedChecks }))
					?.verdict
					?: Verdict.Refused(RefusalScope.Codec, ReasonCode.VIDEO_CODEC_MISSING, answer.proof)
		}
	}
}

/** The facts a combination or a measured refusal names; the ones nobody knows are left out. */
internal fun VideoFacts.combinedValues(): Map<String, FactValue> =
	buildMap {
		put("codec", factOf(codec.id))
		put("width", factOf(width))
		put("height", factOf(height))
		frameRate?.let { put(PropertyName.FRAME_RATE, factOf(it)) }
		bitDepth?.let { put(PropertyName.BIT_DEPTH, factOf(it)) }
		range?.let { put(PropertyName.RANGE, factOf(it.id)) }
		hdrVersion?.let { put(PropertyName.HDR_VERSION, factOf(it)) }
	}

/** One picture against one decoder: one value at a time, then size and frame rate together. */
private class DecoderCheck(
	private val decoder: VideoDecoderFacts,
	private val video: VideoFacts,
	private val needsDecoderChip: Boolean,
) {
	private val longestSide: Int = maxOf(video.width, video.height)

	private val pace: HostAnswer<DecoderPace>? =
		video.frameRate?.let { rate -> decoder.limits.pace(video.width, video.height, rate) }

	// What a person understands goes first; profile and level only explain what no value explains.
	private val checks: List<Verdict?> = if (decoder.takesEveryForm) listOf(hdrVersion()) else allChecks()

	private fun allChecks(): List<Verdict?> =
		listOf(
			bitDepth(),
			chroma(),
			hdrVersion(),
			size(),
			frameRate(),
			sizeAndFrameRate(),
			interlaced(),
			bitrate(),
			profile(),
			level(),
		)

	/** How far a refused picture came: the decoder that came closest gives the reason. */
	val passedChecks: Int = checks.indexOfFirst { check -> check is Verdict.Refused }

	val verdict: Verdict = checks.firstOrNull { check -> check is Verdict.Refused } ?: accepted()

	val rank: Int =
		when (verdict) {
			is Verdict.Refused -> AcceptedAnswer.entries.size
			is Verdict.Accepted -> RANKED_ANSWERS.indexOf(verdict.answer)
		}

	private fun profile(): Verdict? {
		val name: String = video.profile?.lowercase()?.filter(Char::isLetterOrDigit) ?: return null
		return oneOf(decoder.profiles, name, ReasonCode.VIDEO_PROFILE_UNSUPPORTED, PropertyName.PROFILE)
	}

	private fun chroma(): Verdict? {
		val source: Chroma = video.chroma ?: return missingFact()
		val names: HostAnswer<Set<String>> = decoder.chroma.map { known -> known.mapTo(mutableSetOf(), Chroma::id) }
		return oneOf(names, source.id, ReasonCode.VIDEO_CHROMA_UNSUPPORTED, PropertyName.CHROMA)
	}

	private fun bitDepth(): Verdict? {
		val source: Int = video.bitDepth ?: return missingFact()
		val depths: HostAnswer<Set<Int>> = decoder.bitDepths
		return when {
			depths is HostAnswer.NotKnown -> depths.whenNotKnown()
			depths is HostAnswer.Known && source !in depths.value -> {
				val deepest: FactValue = factOf(depths.value.maxOrNull() ?: 0)
				val scope = RefusalScope.Property(PropertyName.BIT_DEPTH, factOf(source), deepest)
				refusedValue(ReasonCode.VIDEO_BIT_DEPTH_UNSUPPORTED, scope, depths.proof)
			}
			else -> null
		}
	}

	private fun hdrVersion(): Verdict? =
		when (video.range) {
			null -> missingFact()
			VideoRange.DOLBY_VISION ->
				video.hdrVersion?.let { version ->
					val reason = ReasonCode.VIDEO_HDR_FORMAT_UNSUPPORTED
					oneOf(decoder.hdrVersions, version, reason, PropertyName.HDR_VERSION)
				}
			else -> null
		}

	private fun size(): Verdict? {
		val limit: HostAnswer<Int> = decoder.limits.longestSide(isPortrait = video.height > video.width)
		return upTo(limit, longestSide, ReasonCode.VIDEO_SIZE_UNSUPPORTED, PropertyName.SIZE)
	}

	private fun frameRate(): Verdict? {
		val source: Double = video.frameRate ?: return missingFact()
		return upTo(
			decoder.limits.frameRate(),
			source,
			ReasonCode.VIDEO_FRAME_RATE_UNSUPPORTED,
			PropertyName.FRAME_RATE,
		)
	}

	private fun level(): Verdict? {
		val source: Double = video.level?.takeIf(LEVEL_TEXT::matches)?.toDouble() ?: return null
		return upTo(decoder.maxLevel, source, ReasonCode.VIDEO_LEVEL_UNSUPPORTED, PropertyName.LEVEL)
	}

	private fun bitrate(): Verdict? {
		val source: Int = video.bitrate ?: return null
		val limit: HostAnswer<Int> = decoder.maxBitrate.map { bits -> bits / BITS_PER_KILOBIT }
		val kilobits: Int = source / BITS_PER_KILOBIT
		return upTo(limit, kilobits, ReasonCode.VIDEO_BITRATE_UNSUPPORTED, PropertyName.BITRATE)
	}

	private fun interlaced(): Verdict? {
		val isInterlaced: Boolean = video.isInterlaced ?: return missingFact()
		val answer: HostAnswer<Boolean> = decoder.playsInterlaced
		return when {
			!isInterlaced -> null
			answer is HostAnswer.Known && !answer.value ->
				refusedValue(
					ReasonCode.VIDEO_INTERLACED_UNSUPPORTED,
					RefusalScope.Property(PropertyName.INTERLACED, FactValue.Flag(true), FactValue.Flag(false)),
					answer.proof,
				)
			else -> answer.whenNotKnown()
		}
	}

	private fun sizeAndFrameRate(): Verdict? =
		when {
			pace is HostAnswer.Known && pace.value == DecoderPace.TOO_MUCH ->
				Verdict.Refused(
					RefusalScope.Combination(video.combinedValues()),
					ReasonCode.VIDEO_COMBINATION_UNSUPPORTED,
					pace.proof,
				)
			hasNoChip -> null
			else -> pace?.whenNotKnown()
		}

	private val hasNoChip: Boolean
		get() = needsDecoderChip && decoder.isChip.let { it is HostAnswer.Known && !it.value }

	private fun accepted(): Verdict {
		val open: List<Verdict> = checks.filterNotNull()
		val proof: Proof = (pace as? HostAnswer.Known)?.proof ?: Proof.NotKnown
		return when {
			// A missing chip is missing at every value, so an unknown value does not hide it.
			hasNoChip -> plays(ReasonCode.NO_DECODER_CHIP, proof)
			open.isNotEmpty() -> open.firstOrNull { it.reason == ReasonCode.SOURCE_VALUE_MISSING } ?: open.first()
			decoder.takesEveryForm && !needsDecoderChip -> softwareYes()
			pace is HostAnswer.Known && pace.value == DecoderPace.SMOOTH ->
				playsWell(ReasonCode.SYSTEM_SAYS_SMOOTH, proof)
			else -> plays(ReasonCode.SYSTEM_SAYS_ROUGH, proof)
		}
	}

	// "No chip" is only said when the device has none; a chip the player leaves alone is not that.
	private fun softwareYes(): Verdict {
		val path: HostAnswer<Boolean> = decoder.isChip
		val hasNone: Boolean = path.orNull() == false && decoder.hasChipOnBoard.orNull() == false
		val reason: ReasonCode = if (hasNone) ReasonCode.NO_DECODER_CHIP else ReasonCode.SYSTEM_SAYS_YES
		return playsWell(reason, (path as? HostAnswer.Known)?.proof ?: Proof.NotKnown)
	}

	private companion object {
		val RANKED_ANSWERS: List<AcceptedAnswer> =
			listOf(AcceptedAnswer.PLAYS_WELL, AcceptedAnswer.NOT_KNOWN, AcceptedAnswer.PLAYS)

		// "5.1", never the bitstream number "153": that would compare as a far too high level.
		val LEVEL_TEXT: Regex = Regex("""\d(\.\d)?""")
	}
}
