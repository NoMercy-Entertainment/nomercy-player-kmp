// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

/** One profile of a video codec and the codec string that asks for it. */
internal class VideoProfileQuestion(
	val profile: String,
	val bitDepth: Int,
	val codecs: String,
)

internal class VideoCodecQuestions(
	/** The four-character code VideoToolbox knows the codec by. */
	val codecType: UInt,
	val profiles: List<VideoProfileQuestion>,
	/** Dolby Vision profile to the codec string that asks for it. */
	val dolbyVision: Map<String, String> = emptyMap(),
)

private const val H264_CODEC_TYPE: UInt = 0x61766331u
private const val H265_CODEC_TYPE: UInt = 0x68766331u
private const val AV1_CODEC_TYPE: UInt = 0x61763031u
private const val VP9_CODEC_TYPE: UInt = 0x76703039u

private const val EIGHT_BITS = 8
private const val TEN_BITS = 10

private val H264_QUESTIONS =
	VideoCodecQuestions(
		H264_CODEC_TYPE,
		listOf(
			VideoProfileQuestion(VideoProfileName.BASELINE, EIGHT_BITS, "avc1.42E01E"),
			VideoProfileQuestion(VideoProfileName.MAIN, EIGHT_BITS, "avc1.4D401E"),
			VideoProfileQuestion(VideoProfileName.HIGH, EIGHT_BITS, "avc1.640028"),
			VideoProfileQuestion(VideoProfileName.HIGH10, TEN_BITS, "avc1.6E0033"),
		),
	)

private val H265_QUESTIONS =
	VideoCodecQuestions(
		H265_CODEC_TYPE,
		listOf(
			VideoProfileQuestion(VideoProfileName.MAIN, EIGHT_BITS, "hvc1.1.6.L150.B0"),
			VideoProfileQuestion(VideoProfileName.MAIN10, TEN_BITS, "hvc1.2.4.L120.B0"),
		),
		dolbyVision = mapOf("5" to "dvh1.05.06", "8.1" to "dvh1.08.06", "8.4" to "dvh1.08.06"),
	)

private val AV1_QUESTIONS =
	VideoCodecQuestions(
		AV1_CODEC_TYPE,
		listOf(
			VideoProfileQuestion(VideoProfileName.MAIN, EIGHT_BITS, "av01.0.05M.08"),
			VideoProfileQuestion(VideoProfileName.MAIN10, TEN_BITS, "av01.0.08M.10"),
		),
		dolbyVision = mapOf("10.0" to "dav1.10.06"),
	)

private val VP9_QUESTIONS =
	VideoCodecQuestions(
		VP9_CODEC_TYPE,
		listOf(
			VideoProfileQuestion(VideoProfileName.MAIN, EIGHT_BITS, "vp09.00.50.08"),
			VideoProfileQuestion(VideoProfileName.MAIN10, TEN_BITS, "vp09.02.50.10"),
		),
	)

internal val APPLE_VIDEO_QUESTIONS: Map<VideoCodec, VideoCodecQuestions> =
	mapOf(
		VideoCodec.H264 to H264_QUESTIONS,
		VideoCodec.H265 to H265_QUESTIONS,
		VideoCodec.AV1 to AV1_QUESTIONS,
		VideoCodec.VP9 to VP9_QUESTIONS,
	)

private fun inMp4(codecs: String): String = "audio/mp4; codecs=\"$codecs\""

/** The whole MIME question per sound codec; a codec that is not here has no question to ask. */
internal val APPLE_SOUND_QUESTIONS: Map<SoundCodec, String> =
	mapOf(
		SoundCodec.AAC to inMp4("mp4a.40.2"),
		SoundCodec.EAC3 to inMp4("ec-3"),
		SoundCodec.AC3 to inMp4("ac-3"),
		SoundCodec.FLAC to inMp4("fLaC"),
		SoundCodec.OPUS to inMp4("Opus"),
		SoundCodec.MP3 to "audio/mpeg",
		SoundCodec.DTS to inMp4("dtsc"),
		SoundCodec.TRUEHD to inMp4("mlpa"),
	)
