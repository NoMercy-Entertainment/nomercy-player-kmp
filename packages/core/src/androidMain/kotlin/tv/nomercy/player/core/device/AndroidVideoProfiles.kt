// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import android.media.MediaCodecInfo.CodecProfileLevel

// What the platform's profile and level numbers mean, per codec: the numbers overlap between codecs.

private val EIGHT_BIT: Set<Int> = setOf(8)
private val TEN_BIT: Set<Int> = setOf(8, 10)
private val TWELVE_BIT: Set<Int> = setOf(10, 12)
private val WITH_422: Set<Chroma> = setOf(Chroma.YUV420, Chroma.YUV422)
private val WITH_444: Set<Chroma> = Chroma.entries.toSet()

// Every H.264 decoder of these profiles also opens the ones it contains.
private val AVC_SIMPLEST: Set<String> = setOf("constrainedbaseline")
private val AVC_CONSTRAINED_HIGH: Set<String> = AVC_SIMPLEST + "constrainedhigh"
private val AVC_HIGH: Set<String> = AVC_CONSTRAINED_HIGH + VideoProfileName.MAIN + VideoProfileName.HIGH
private val AVC_HIGH_10: Set<String> = AVC_HIGH + VideoProfileName.HIGH10
private val AVC_HIGH_422: Set<String> = AVC_HIGH_10 + "high422"

private val AVC_PROFILES: Map<Int, ProfileMeaning> =
	mapOf(
		CodecProfileLevel.AVCProfileBaseline to ProfileMeaning(AVC_SIMPLEST + VideoProfileName.BASELINE, EIGHT_BIT),
		CodecProfileLevel.AVCProfileConstrainedBaseline to ProfileMeaning(AVC_SIMPLEST, EIGHT_BIT),
		CodecProfileLevel.AVCProfileMain to ProfileMeaning(AVC_SIMPLEST + VideoProfileName.MAIN, EIGHT_BIT),
		CodecProfileLevel.AVCProfileExtended to ProfileMeaning(setOf("extended"), EIGHT_BIT),
		CodecProfileLevel.AVCProfileConstrainedHigh to ProfileMeaning(AVC_CONSTRAINED_HIGH, EIGHT_BIT),
		CodecProfileLevel.AVCProfileHigh to ProfileMeaning(AVC_HIGH, EIGHT_BIT),
		CodecProfileLevel.AVCProfileHigh10 to ProfileMeaning(AVC_HIGH_10, TEN_BIT),
		CodecProfileLevel.AVCProfileHigh422 to ProfileMeaning(AVC_HIGH_422, TEN_BIT, WITH_422),
		CodecProfileLevel.AVCProfileHigh444 to ProfileMeaning(AVC_HIGH_422 + "high444", TEN_BIT, WITH_444),
	)

private val HEVC_MAIN_10 = ProfileMeaning(setOf(VideoProfileName.MAIN10, VideoProfileName.MAIN), TEN_BIT)

private val HEVC_PROFILES: Map<Int, ProfileMeaning> =
	mapOf(
		CodecProfileLevel.HEVCProfileMain to ProfileMeaning(setOf(VideoProfileName.MAIN), EIGHT_BIT),
		CodecProfileLevel.HEVCProfileMain10 to HEVC_MAIN_10,
		CodecProfileLevel.HEVCProfileMain10HDR10 to HEVC_MAIN_10,
		CodecProfileLevel.HEVCProfileMain10HDR10Plus to HEVC_MAIN_10,
	)

// An AV1 file calls its profile "Main" at 8 and at 10 bits.
private val AV1_MAIN_10 = ProfileMeaning(setOf(VideoProfileName.MAIN10, VideoProfileName.MAIN), TEN_BIT)

private val AV1_PROFILES: Map<Int, ProfileMeaning> =
	mapOf(
		CodecProfileLevel.AV1ProfileMain8 to ProfileMeaning(setOf(VideoProfileName.MAIN), EIGHT_BIT),
		CodecProfileLevel.AV1ProfileMain10 to AV1_MAIN_10,
		CodecProfileLevel.AV1ProfileMain10HDR10 to AV1_MAIN_10,
		CodecProfileLevel.AV1ProfileMain10HDR10Plus to AV1_MAIN_10,
	)

private val VP9_DEEP = ProfileMeaning(setOf("profile2"), TWELVE_BIT)
private val VP9_DEEP_444 = ProfileMeaning(setOf("profile3"), TWELVE_BIT, WITH_444)

private val VP9_PROFILES: Map<Int, ProfileMeaning> =
	mapOf(
		CodecProfileLevel.VP9Profile0 to ProfileMeaning(setOf("profile0"), EIGHT_BIT),
		CodecProfileLevel.VP9Profile1 to ProfileMeaning(setOf("profile1"), EIGHT_BIT, WITH_444),
		CodecProfileLevel.VP9Profile2 to VP9_DEEP,
		CodecProfileLevel.VP9Profile2HDR to VP9_DEEP,
		CodecProfileLevel.VP9Profile2HDR10Plus to VP9_DEEP,
		CodecProfileLevel.VP9Profile3 to VP9_DEEP_444,
		CodecProfileLevel.VP9Profile3HDR to VP9_DEEP_444,
		CodecProfileLevel.VP9Profile3HDR10Plus to VP9_DEEP_444,
	)

internal val PROFILE_MEANINGS: Map<VideoCodec, Map<Int, ProfileMeaning>> =
	mapOf(
		VideoCodec.H264 to AVC_PROFILES,
		VideoCodec.H265 to HEVC_PROFILES,
		VideoCodec.AV1 to AV1_PROFILES,
		VideoCodec.VP9 to VP9_PROFILES,
	)

/** Codecs that only exist in 8 bits with 4:2:0 color in the files a player gets. */
internal val EIGHT_BIT_CODECS: Set<VideoCodec> =
	setOf(VideoCodec.VP8, VideoCodec.VC1, VideoCodec.MPEG4, VideoCodec.H263)

/** The Dolby Vision profiles of `video/dolby-vision` decoders, under the codec that carries the picture. */
internal val DOLBY_VISION_VERSIONS: Map<VideoCodec, Map<Int, Set<String>>> =
	mapOf(
		VideoCodec.H264 to mapOf(CodecProfileLevel.DolbyVisionProfileDvavSe to setOf("9")),
		VideoCodec.H265 to
			mapOf(
				CodecProfileLevel.DolbyVisionProfileDvheDtr to setOf("4"),
				CodecProfileLevel.DolbyVisionProfileDvheStn to setOf("5"),
				CodecProfileLevel.DolbyVisionProfileDvheDtb to setOf("7"),
				CodecProfileLevel.DolbyVisionProfileDvheSt to setOf("8", "8.1", "8.2", "8.4"),
			),
		VideoCodec.AV1 to mapOf(CodecProfileLevel.DolbyVisionProfileDvav110 to setOf("10", "10.0", "10.1", "10.4")),
	)

/** Media3 plays the base picture of these with the plain decoder of the codec. */
internal val DOLBY_VISION_BASE_VERSIONS: Map<VideoCodec, Set<String>> =
	mapOf(
		VideoCodec.H264 to setOf("9"),
		VideoCodec.H265 to setOf("4", "8", "8.1", "8.2", "8.4"),
		VideoCodec.AV1 to setOf("10", "10.0", "10.1", "10.4"),
	)

// Every level constant is one bit; its place in the list is the number of that bit.
private val AVC_LEVELS: List<Double> =
	listOf(1.0, 1.0, 1.1, 1.2, 1.3, 2.0, 2.1, 2.2, 3.0, 3.1, 3.2, 4.0, 4.1, 4.2, 5.0, 5.1, 5.2, 6.0, 6.1, 6.2)

// Two bits per level: the main and the high tier.
private val HEVC_LEVELS: List<Double> =
	listOf(1.0, 2.0, 2.1, 3.0, 3.1, 4.0, 4.1, 5.0, 5.1, 5.2, 6.0, 6.1, 6.2).flatMap { level -> listOf(level, level) }

private val AV1_LEVELS: List<Double> =
	(2..7).flatMap { major -> List(4) { minor -> "$major.$minor".toDouble() } }

private val VP9_LEVELS: List<Double> =
	listOf(1.0, 1.1, 2.0, 2.1, 3.0, 3.1, 4.0, 4.1, 5.0, 5.1, 5.2, 6.0, 6.1, 6.2)

private val LEVELS: Map<VideoCodec, List<Double>> =
	mapOf(
		VideoCodec.H264 to AVC_LEVELS,
		VideoCodec.H265 to HEVC_LEVELS,
		VideoCodec.AV1 to AV1_LEVELS,
		VideoCodec.VP9 to VP9_LEVELS,
	)

internal fun highestLevel(
	codec: VideoCodec,
	constants: List<Int>,
): Double? =
	constants
		.filter { constant -> constant > 0 }
		.mapNotNull { constant ->
			LEVELS[codec]?.getOrNull(constant.takeHighestOneBit().countTrailingZeroBits())
		}.maxOrNull()
