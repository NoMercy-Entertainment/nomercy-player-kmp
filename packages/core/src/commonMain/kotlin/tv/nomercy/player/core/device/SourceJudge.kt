// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import tv.nomercy.player.core.media.normalizeLanguage

/** What the viewer and the connection ask for at this moment. */
public data class PlaybackWishes(
	/** ISO 639-2. Null: the first track the device can make heard. */
	val soundLanguage: String? = null,
	/** Sound goes out unmixed right now; only then a track is called bit-perfect. */
	val isBitPerfect: Boolean = false,
	/** In bits per second. Null: the line is not measured. */
	val lineBitrate: Int? = null,
	/** The height of the box the picture is drawn in, in pixels. Null: as tall as the tallest version. */
	val boxHeight: Int? = null,
	/** While the device is hot, saves power or lacks memory, a picture with a longer side is tried last. */
	val easyLongestSide: Int = EASY_LONGEST_SIDE,
	/** The video codecs to take first between two pictures that play equally well. */
	val videoCodecOrder: List<VideoCodec> = emptyList(),
	/** The viewer asked for unmixed sound and this engine can ask the output for it. */
	val wantsBitPerfect: Boolean = false,
) {
	public companion object {
		public const val EASY_LONGEST_SIDE: Int = 1920
	}
}

/** A failure seen while playing. */
public data class MeasuredFailure(
	val sourceId: String,
	val reason: ReasonCode,
	val atSeconds: Double,
	/** True when the decoder that failed is the one of the sound. */
	val isSoundDecoder: Boolean = false,
	/** The source never came out as it should, from its first second: the sign of a device that cannot. */
	val isFromStart: Boolean = false,
	/** True when the engine did not say which decoder failed. */
	val isStreamUnknown: Boolean = false,
) {
	/** A failure of the sound never blames the picture. */
	internal val isSound: Boolean get() = isSoundDecoder || reason == ReasonCode.MEASURED_NO_SOUND
}

/** A hot or busy device stutters for the moment; that says nothing about what it can. */
internal fun MeasuredFailure.on(host: DeviceHost): MeasuredFailure {
	val isOfThisMoment: Boolean = reason == ReasonCode.MEASURED_DROPPED_FRAMES && host.strains().isNotEmpty()
	return if (isOfThisMoment) copy(isFromStart = false) else this
}

public data class SourceJudgeOptions(
	val host: () -> DeviceHost,
	val needsChip: Boolean? = null,
	val measured: ((PlayableSource, SoundFacts?) -> List<MeasuredFailure>)? = null,
	val restrictions: (() -> List<Restriction>)? = null,
	val loadSizeLimit: Int = PlaybackWishes.EASY_LONGEST_SIDE,
) {
	internal fun device(): DeviceHost {
		val current = host()
		if (needsChip == null && restrictions == null) return current
		return object : DeviceHost by current {
			override val needsDecoderChip: Boolean = needsChip ?: current.needsDecoderChip

			override fun restrictions(): List<Restriction> = restrictions?.invoke() ?: current.restrictions()
		}
	}
}

/** Asks the device about a source, part by part. The host is read once, so one judge gives one moment. */
public class SourceJudge(
	private val host: DeviceHost,
	private val wishes: PlaybackWishes = PlaybackWishes(),
	private val failures: List<MeasuredFailure> = emptyList(),
	/** What earlier playback showed. Left out, only the device is asked. */
	private val memory: MeasuredMemory? = null,
) {
	private val containers: HostAnswer<List<SourceContainer>> = host.containers()
	private val screen: ScreenFacts = host.screen()
	private val output: SoundOutputFacts = host.soundOutput()
	private val strain: DeviceStrain? = host.strains().minOrNull()
	private val restrictions: List<Restriction> = host.restrictions()
	private val videoJudge = VideoDecoderJudge(host.videoDecoders, host.needsDecoderChip)
	private val soundJudge = SoundJudge(host.soundDecoders, output, wishes)
	private var measuredResults: ((PlayableSource, SoundFacts?) -> List<MeasuredFailure>)? = null

	public constructor(options: SourceJudgeOptions) : this(
		host = options.device(),
		wishes = PlaybackWishes(easyLongestSide = options.loadSizeLimit),
	) {
		measuredResults = options.measured
	}

	/** One verdict for each part this source has. */
	public fun judge(source: PlayableSource): Map<Part, Verdict> {
		val track: JudgedTrack? = wantedTrack(source.sound)
		val verdicts: MutableMap<Part, Verdict> = mutableMapOf(Part.CONTAINER to containerVerdict(source, track?.facts))
		source.video?.let { video ->
			val decoder: Verdict = held(Part.VIDEO_DECODER, videoJudge.judge(video), video)
			verdicts[Part.VIDEO_DECODER] = if (decoder is Verdict.Refused) decoder else strainVerdict(video) ?: decoder
			verdicts[Part.SCREEN] = held(Part.SCREEN, screenVerdict(video), video)
		}
		track?.let {
			verdicts[Part.SOUND_DECODER] = it.verdicts.decoder
			verdicts[Part.SOUND_OUTPUT] = it.verdicts.output
		}
		source.bitrate?.let { bitrate -> verdicts[Part.LINE] = lineVerdict(bitrate) }
		val prior = measuredResults?.invoke(source, track?.facts) ?: memory?.find(source, track?.facts).orEmpty()
		(prior + failures.filter { failure -> failure.sourceId == source.id })
			.map { failure -> measuredVerdict(failure, source, track?.facts) }
			.filter { (part, verdict) -> verdict is Verdict.Refused || verdicts[part] !is Verdict.Refused }
			.forEach { measured -> verdicts += measured }
		return verdicts
	}

	private data class JudgedTrack(
		val facts: SoundFacts,
		val verdicts: SoundVerdicts,
	)

	private fun wantedTrack(tracks: List<SoundFacts>): JudgedTrack? {
		val judged: List<JudgedTrack> = tracks.map { track -> JudgedTrack(track, soundVerdicts(track)) }
		val wanted: String? = normalizeLanguage(wishes.soundLanguage)
		return judged.firstOrNull { it.facts.language != null && normalizeLanguage(it.facts.language) == wanted }
			?: judged.firstOrNull { it.verdicts.isHeard }
			?: judged.firstOrNull()
	}

	private fun soundVerdicts(track: SoundFacts): SoundVerdicts {
		val judged: SoundVerdicts = soundJudge.judge(track)
		// The shared rule lets a silent output play. Here nobody asked the output, so nothing is known.
		val verdicts: SoundVerdicts =
			if (host === UnaskedDeviceHost) judged.copy(output = notKnown(ReasonCode.SYSTEM_NO_ANSWER)) else judged
		val held: Restriction = restrictions.firstOrNull { it.holdsBack(track, verdicts) } ?: return verdicts
		val source: FactValue = track.channels?.let { factOf(it) } ?: held.source
		return verdicts.copy(output = held.copy(source = if (held.isSurround) source else held.source).toVerdict())
	}

	private val Restriction.isSurround: Boolean
		get() = property == PropertyName.SURROUND_SETTING

	// Surround turned off only holds back sound that goes to the output untouched. A system then hides the
	// format from its answer, so a restriction that names the codec also explains sound that is not heard.
	private fun Restriction.holdsBack(
		track: SoundFacts,
		verdicts: SoundVerdicts,
	): Boolean {
		val isForTrack: Boolean = part == Part.SOUND_OUTPUT && (soundCodec == null || soundCodec == track.codec)
		return when {
			!isForTrack -> false
			!isSurround -> verdicts.isHeard
			verdicts.decoder !is Verdict.Refused -> false
			output.type == SoundOutputType.SPEAKER || output.type == SoundOutputType.HEADPHONES -> false
			else -> (verdicts.isHeard || soundCodec != null) && untouched.passesOn(track)
		}
	}

	private fun held(
		part: Part,
		verdict: Verdict,
		video: VideoFacts,
	): Verdict {
		val restriction: Restriction? = restrictions.firstOrNull { it.part == part && it.holdsBack(video) }
		return if (verdict is Verdict.Refused) verdict else restriction?.toVerdict() ?: verdict
	}

	private fun Restriction.holdsBack(video: VideoFacts): Boolean {
		val isForCodec: Boolean = videoCodec == null || videoCodec == video.codec
		val isForRange: Boolean = property != PropertyName.HDR_SETTING || video.range != VideoRange.SDR
		return isForCodec && isForRange
	}

	private fun strainVerdict(video: VideoFacts): Verdict? {
		val longestSide: Int = maxOf(video.width, video.height)
		val easySide: Int = wishes.easyLongestSide
		return strain?.takeIf { longestSide > easySide }?.let { held ->
			val scope = RefusalScope.Property(held.property, factOf(longestSide), factOf(easySide), isTemporary = true)
			refusedValue(held.reason, scope, Proof.Asked(held.property, held.reason.id))
		}
	}

	private fun Restriction.toVerdict(): Verdict =
		Verdict.Refused(
			RefusalScope.Property(property, source, device, isTemporary = true),
			reason,
			Proof.Asked(property, device.toString()),
		)

	private fun containerVerdict(
		source: PlayableSource,
		track: SoundFacts?,
	): Verdict {
		if (source.container == SourceContainer.OTHER) return notKnown(ReasonCode.SYSTEM_NO_ANSWER)
		val names: HostAnswer<Set<String>> = containers.map { known -> known.mapTo(linkedSetOf(), SourceContainer::id) }
		return oneOf(names, source.container.id, ReasonCode.CONTAINER_UNSUPPORTED, PropertyName.CONTAINER)
			?: pairVerdict(source, track)
	}

	private fun pairVerdict(
		source: PlayableSource,
		track: SoundFacts?,
	): Verdict {
		val container: SourceContainer = source.container
		val reads: HostAnswer<Boolean> = host.reads(container, source.video?.codec, track?.codec)
		val values: Map<String, FactValue> =
			listOfNotNull(
				PropertyName.CONTAINER to factOf(container.id),
				source.video?.let { "video_codec" to factOf(it.codec.id) },
				track?.let { "sound_codec" to factOf(it.codec.id) },
			).toMap()
		return when {
			reads is HostAnswer.NotKnown -> notKnown(reads.reason, reads.proof)
			reads is HostAnswer.Known && !reads.value ->
				Verdict.Refused(
					RefusalScope.Combination(values),
					ReasonCode.CONTAINER_CODEC_PAIR_UNSUPPORTED,
					reads.proof,
				)
			else -> playsWell(ReasonCode.SYSTEM_SAYS_YES, Proof.Asked("container", container.id))
		}
	}

	private fun screenVerdict(video: VideoFacts): Verdict {
		val range: VideoRange? = video.range
		val shown: HostAnswer<Set<VideoRange>> = screen.ranges
		return when {
			range == null -> missingFact()
			range == VideoRange.SDR -> playsWell(ReasonCode.SCREEN_SHOWS_RANGE, Proof.NotKnown)
			shown is HostAnswer.Known -> hdrVerdict(range, video.baseRange(), shown)
			else -> shown.whenNotKnown() ?: missingFact()
		}
	}

	private fun hdrVerdict(
		range: VideoRange,
		baseRange: VideoRange?,
		shown: HostAnswer.Known<Set<VideoRange>>,
	): Verdict {
		val maps: HostAnswer<Boolean> = screen.mapsRange
		return when {
			range in shown.value -> playsWell(ReasonCode.SCREEN_SHOWS_RANGE, shown.proof)
			baseRange in shown.value -> plays(ReasonCode.SCREEN_SHOWS_BASE_RANGE, shown.proof)
			maps is HostAnswer.NotKnown -> notKnown(maps.reason, maps.proof)
			maps is HostAnswer.Known && maps.value -> plays(ReasonCode.SCREEN_RANGE_MAPPED, maps.proof)
			else -> {
				val reason: ReasonCode =
					if (shown.value.isEmpty()) ReasonCode.SCREEN_NO_HDR else ReasonCode.SCREEN_HDR_FORMAT_UNSUPPORTED
				val device: FactValue = factOf(shown.value.map(VideoRange::id).namesOr(VideoRange.SDR.id))
				refusedValue(reason, RefusalScope.Property(PropertyName.RANGE, factOf(range.id), device), shown.proof)
			}
		}
	}

	private fun lineVerdict(bitrate: Int): Verdict {
		val line: Int = wishes.lineBitrate ?: return notKnown(ReasonCode.LINE_NOT_MEASURED)
		val proof = Proof.Asked("line in kbit/s", "${line / BITS_PER_KILOBIT}")
		if (bitrate <= line) return playsWell(ReasonCode.LINE_FITS, proof)
		return refusedValue(
			ReasonCode.LINE_TOO_SLOW,
			RefusalScope.Property(
				PropertyName.BITRATE,
				factOf(bitrate / BITS_PER_KILOBIT),
				factOf(line / BITS_PER_KILOBIT),
				isTemporary = true,
			),
			proof,
		)
	}
}

/** The plain HDR picture inside HDR with extra data; null when there is none, or nobody knows which. */
private fun VideoFacts.baseRange(): VideoRange? =
	when {
		range == VideoRange.HDR10_PLUS -> VideoRange.HDR10
		range != VideoRange.DOLBY_VISION -> null
		hdrVersion == "8.1" -> VideoRange.HDR10
		hdrVersion == "8.4" -> VideoRange.HLG
		else -> null
	}

internal fun measuredVerdict(
	failure: MeasuredFailure,
	source: PlayableSource,
	track: SoundFacts?,
): Pair<Part, Verdict> {
	val proof = Proof.Measured(failure.atSeconds)
	if (failure.reason == ReasonCode.MEASURED_DROPPED_FRAMES) return Part.VIDEO_DECODER to plays(failure.reason, proof)
	if (failure.reason == ReasonCode.SCREEN_HDCP_MISSING) {
		val hdcp = RefusalScope.Property(PropertyName.HDCP, source = null, device = null, isTemporary = true)
		return Part.SCREEN to Verdict.Refused(hdcp, failure.reason, proof)
	}
	val video: VideoFacts? = source.video.takeUnless { failure.isSound }
	val part: Part =
		when {
			failure.reason == ReasonCode.MEASURED_NO_SOUND -> Part.SOUND_OUTPUT
			video == null -> Part.SOUND_DECODER
			else -> Part.VIDEO_DECODER
		}
	val values: Map<String, FactValue> = video?.combinedValues() ?: track?.combinedValues().orEmpty()
	val scope = RefusalScope.Combination(values)
	return part to Verdict.Refused(scope, failure.reason, proof)
}
