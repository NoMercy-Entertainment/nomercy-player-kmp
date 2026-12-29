// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

// H.264 first: a server that transcodes takes the first codec of the list.
private val VIDEO_NAMES: Map<VideoCodec, String> =
	mapOf(
		VideoCodec.H264 to DecodeCodec.H264,
		VideoCodec.H265 to DecodeCodec.H265,
		VideoCodec.AV1 to DecodeCodec.AV1,
		VideoCodec.VP9 to DecodeCodec.VP9,
	)

private val SOUND_NAMES: Map<SoundCodec, String> =
	mapOf(
		SoundCodec.AAC to DecodeCodec.AAC,
		SoundCodec.EAC3 to DecodeCodec.EAC3,
		SoundCodec.AC3 to DecodeCodec.AC3,
		SoundCodec.FLAC to DecodeCodec.FLAC,
		SoundCodec.OPUS to DecodeCodec.OPUS,
		SoundCodec.MP3 to DecodeCodec.MP3,
		SoundCodec.DTS to DecodeCodec.DTS,
		SoundCodec.TRUEHD to DecodeCodec.TRUEHD,
	)

private val CONTAINER_NAMES: Map<SourceContainer, String> =
	mapOf(
		SourceContainer.HLS_TS to DecodeContainer.HLS,
		SourceContainer.HLS_FMP4 to DecodeContainer.HLS,
		SourceContainer.MP4 to DecodeContainer.MP4,
		SourceContainer.WEBM to DecodeContainer.WEBM,
		SourceContainer.DASH to DecodeContainer.DASH,
		SourceContainer.TS to DecodeContainer.TS,
		SourceContainer.MKV to DecodeContainer.MKV,
	)

private val HDR_NAMES: Map<VideoRange, String> =
	mapOf(
		VideoRange.HDR10 to HdrFormat.HDR10,
		VideoRange.HDR10_PLUS to HdrFormat.HDR10_PLUS,
		VideoRange.DOLBY_VISION to HdrFormat.DOLBY_VISION,
		VideoRange.HLG to HdrFormat.HLG,
	)

/** The versions without a base picture: a claim names no version, so it must hold for these too. */
private val DOLBY_VISION_ALONE: Map<VideoCodec, String> = mapOf(VideoCodec.H265 to "5", VideoCodec.AV1 to "10.0")

private const val EIGHT_BITS = 8
private const val SURROUND_CHANNELS = 6
private const val COMMON_FRAME_RATE = 60

/** The older shape has no "not known": these stand where the host tells nothing. */
internal data class UntoldLimits(
	val profiles: Map<VideoCodec, List<String>> = emptyMap(),
	val bitDepth: Int = EIGHT_BITS,
	val frameRate: Int = COMMON_FRAME_RATE,
	val soundChannels: Int = SURROUND_CHANNELS,
	/** Width and height. */
	val picture: Pair<Int, Int> = DecodeResolution.UHD to DecodeResolution.UHD,
)

/** Tells what a [DeviceHost] says in the older shape: one limit per codec, and no "not known". */
internal class DecodeProfileReader(
	private val host: DeviceHost,
	private val untold: UntoldLimits = UntoldLimits(),
) {
	private val judge = SourceJudge(host)
	private val passthrough: List<PassthroughFormat> =
		host
			.soundOutput()
			.passthrough
			.orNull()
			.orEmpty()

	fun read(): DeviceDecodeProfile {
		val video: List<VideoCodecCapability> = VIDEO_NAMES.mapNotNull { (codec, name) -> videoOf(codec, name) }
		return DeviceDecodeProfile(
			video = video,
			audio = SOUND_NAMES.mapNotNull { (codec, name) -> soundOf(codec, name) },
			containers =
				host
					.containers()
					.orNull()
					.orEmpty()
					.mapNotNull(CONTAINER_NAMES::get)
					.distinct(),
			supportsHdr = video.any { it.hdrFormats.isNotEmpty() },
		)
	}

	// The limits come from the decoder the player tries first; a second engine has none of its own.
	private fun videoOf(
		codec: VideoCodec,
		name: String,
	): VideoCodecCapability? {
		val decoders: List<VideoDecoderFacts> =
			host.videoDecoders
				.decoders(codec)
				.orNull()
				.orEmpty()
		val first: VideoDecoderFacts = decoders.firstOrNull() ?: return null
		return VideoCodecCapability(
			codec = name,
			profiles =
				decoders
					.flatMap { it.profiles.orNull().orEmpty() }
					.distinct()
					.ifEmpty { untold.profiles[codec].orEmpty() },
			maxBitDepth = decoders.flatMap { it.bitDepths.orNull().orEmpty() }.maxOrNull() ?: untold.bitDepth,
			maxWidth = first.limits.longestSide(isPortrait = false).orNull() ?: untold.picture.first,
			maxHeight = first.limits.longestSide(isPortrait = true).orNull() ?: untold.picture.second,
			maxFramerate =
				first.limits
					.frameRate()
					.orNull()
					?.toInt() ?: untold.frameRate,
			hdrFormats = HDR_NAMES.filterKeys { range -> playsHdr(codec, range, decoders) }.values.toList(),
			maxBitrateKbps = first.maxBitrate.orNull()?.div(BITS_PER_KILOBIT) ?: DeviceDecodeProfile.NO_CAP,
		)
	}

	private fun playsHdr(
		codec: VideoCodec,
		range: VideoRange,
		decoders: List<VideoDecoderFacts>,
	): Boolean {
		val version: String? = DOLBY_VISION_ALONE[codec].takeIf { range == VideoRange.DOLBY_VISION }
		if (range == VideoRange.DOLBY_VISION && version == null) return false
		val picture: VideoFacts = smallHdrPicture(codec, range, version)
		val canDecode = decoders.any { it.takesEveryForm || picture.bitDepth in it.bitDepths.orNull().orEmpty() }
		if (!canDecode) return false
		return judge.judge(askedSource(video = picture)).values.none { it is Verdict.Refused }
	}

	private fun soundOf(
		codec: SoundCodec,
		name: String,
	): AudioCodecCapability? {
		val decoders: List<SoundDecoderFacts> =
			host.soundDecoders
				.decoders(codec)
				.orNull()
				.orEmpty()
		val output: Verdict? = judge.judge(askedSource(sound = SoundFacts(codec)))[Part.SOUND_OUTPUT]
		val untouched: PassthroughFormat? =
			passthrough
				.firstOrNull { it.codec == codec }
				?.takeIf { output?.reason == ReasonCode.OUTPUT_PASSTHROUGH }
		if (decoders.isEmpty() && untouched == null) return null
		val channels: List<HostAnswer<Int>> = decoders.map { it.maxChannels } + listOfNotNull(untouched?.maxChannels)
		return AudioCodecCapability(
			codec = name,
			maxChannels = channels.mapNotNull { it.orNull() }.maxOrNull() ?: untold.soundChannels,
			passthrough = untouched != null,
			decode = decoders.isNotEmpty(),
		)
	}
}
