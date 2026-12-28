// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

private const val DECODER_NAME = "AVFoundation"
private const val MIME_QUESTION = "isPlayableExtendedMIMEType"

private val NOT_TOLD = HostAnswer.NotKnown(ReasonCode.SYSTEM_NO_ANSWER)

private fun <Value> asked(
	question: String,
	value: Value,
): HostAnswer<Value> = HostAnswer.Known(value, Proof.Asked(question, value.toString()))

internal fun AppleSystem.playsInMp4(codecs: String): Boolean = plays("video/mp4; codecs=\"$codecs\"")

internal class AppleVideoDecoders(
	private val system: AppleSystem,
) : VideoDecoderHost {
	// AVFoundation is the one decoder an AVPlayer app gets; no profile that opens means none.
	override fun decoders(codec: VideoCodec): HostAnswer<List<VideoDecoderFacts>> {
		val questions: VideoCodecQuestions = APPLE_VIDEO_QUESTIONS[codec] ?: return NOT_TOLD
		val open: List<VideoProfileQuestion> = questions.profiles.filter { system.playsInMp4(it.codecs) }
		val facts: List<VideoDecoderFacts> = if (open.isEmpty()) emptyList() else listOf(factsOf(questions, open))
		return HostAnswer.Known(facts, Proof.Asked(MIME_QUESTION, open.size.toString()))
	}

	private fun factsOf(
		questions: VideoCodecQuestions,
		open: List<VideoProfileQuestion>,
	): VideoDecoderFacts {
		val dolbyVision: Set<String> = questions.dolbyVision.filterValues(system::playsInMp4).keys
		return VideoDecoderFacts(
			name = DECODER_NAME,
			isChip = asked("VTIsHardwareDecodeSupported", system.decodesInHardware(questions.codecType)),
			profiles = asked(MIME_QUESTION, open.mapTo(linkedSetOf()) { it.profile }),
			bitDepths = asked(MIME_QUESTION, open.mapTo(linkedSetOf()) { it.bitDepth }),
			chroma = NOT_TOLD,
			hdrVersions = asked(MIME_QUESTION, dolbyVision),
			maxLevel = NOT_TOLD,
			maxBitrate = NOT_TOLD,
			playsInterlaced = NOT_TOLD,
			limits = ApplePictureLimits,
		)
	}
}

/** Apple tells no size, frame rate or smoothness before a picture plays. */
private object ApplePictureLimits : PictureLimits {
	override fun longestSide(isPortrait: Boolean): HostAnswer<Int> = NOT_TOLD

	override fun frameRate(): HostAnswer<Double> = NOT_TOLD

	override fun pace(
		width: Int,
		height: Int,
		frameRate: Double,
	): HostAnswer<DecoderPace> = NOT_TOLD
}

internal class AppleSoundDecoders(
	private val system: AppleSystem,
) : SoundDecoderHost {
	override fun decoders(codec: SoundCodec): HostAnswer<List<SoundDecoderFacts>> {
		val question: String = APPLE_SOUND_QUESTIONS[codec] ?: return NOT_TOLD
		val facts =
			SoundDecoderFacts(
				name = DECODER_NAME,
				versions = NOT_TOLD,
				maxChannels = NOT_TOLD,
				sampleRatesHz = NOT_TOLD,
				maxBitDepth = NOT_TOLD,
			)
		val isPlayed: Boolean = system.plays(question)
		return HostAnswer.Known(listOfNotNull(facts.takeIf { isPlayed }), Proof.Asked(MIME_QUESTION, "$isPlayed"))
	}
}
