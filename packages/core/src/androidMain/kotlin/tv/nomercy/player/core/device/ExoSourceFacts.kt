// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.CodecSpecificDataUtil
import androidx.media3.common.util.UnstableApi
import tv.nomercy.player.core.media.DynamicRange as MediaDynamicRange

// What ExoPlayer knows about a track, as facts that can be judged. What it leaves out stays unknown.

private val CONTAINER_MIME_TYPES: Map<String, SourceContainer> =
	mapOf(
		MimeTypes.VIDEO_MP4 to SourceContainer.MP4,
		MimeTypes.APPLICATION_MP4 to SourceContainer.MP4,
		MimeTypes.VIDEO_MATROSKA to SourceContainer.MKV,
		MimeTypes.VIDEO_WEBM to SourceContainer.WEBM,
		MimeTypes.VIDEO_MP2T to SourceContainer.TS,
	)

private val PLAYLIST_CONTAINERS: Map<SourceContainer, SourceContainer> =
	mapOf(SourceContainer.MP4 to SourceContainer.HLS_FMP4, SourceContainer.TS to SourceContainer.HLS_TS)

private val TRANSFER_RANGES: Map<Int, VideoRange> =
	mapOf(
		C.COLOR_TRANSFER_SDR to VideoRange.SDR,
		C.COLOR_TRANSFER_ST2084 to VideoRange.HDR10,
		C.COLOR_TRANSFER_HLG to VideoRange.HLG,
	)

internal fun MediaDynamicRange.toVideoRange(): VideoRange =
	when (this) {
		MediaDynamicRange.Sdr -> VideoRange.SDR
		MediaDynamicRange.Hdr10 -> VideoRange.HDR10
		MediaDynamicRange.Hdr10Plus -> VideoRange.HDR10_PLUS
		MediaDynamicRange.HlG -> VideoRange.HLG
		MediaDynamicRange.DolbyVision -> VideoRange.DOLBY_VISION
	}

private const val DOLBY_VISION_AV1 = "dav1"
private const val DEEPEST_COMMON = 10

private fun Int.orNull(): Int? = takeIf { it != Format.NO_VALUE }

/** Null when the format has no picture, or no size to judge. */
@OptIn(UnstableApi::class)
internal fun Format.toSource(
	id: String,
	isPlaylist: Boolean,
	declaredRange: VideoRange?,
	sound: Format?,
): SourceVersion? {
	val video: VideoFacts = videoFacts(declaredRange) ?: return null
	val file: SourceContainer = CONTAINER_MIME_TYPES[containerMimeType] ?: SourceContainer.OTHER
	return SourceVersion(
		id = id,
		url = "",
		container = if (isPlaylist) PLAYLIST_CONTAINERS[file] ?: SourceContainer.OTHER else file,
		bitrate = bitrate.orNull(),
		video = video,
		sound = listOfNotNull(sound?.soundFacts()),
	)
}

@OptIn(UnstableApi::class)
private fun Format.videoFacts(declaredRange: VideoRange?): VideoFacts? {
	val mime: String? = MimeTypes.getVideoMediaMimeType(codecs) ?: sampleMimeType
	val isDolbyVision: Boolean = mime == MimeTypes.VIDEO_DOLBY_VISION
	val codec: VideoCodec = if (isDolbyVision) dolbyVisionCodec() else videoCodecOf(mime)
	val shownWidth: Int? = width.orNull()
	val shownHeight: Int? = height.orNull()
	if (shownWidth == null || shownHeight == null) return null
	return VideoFacts(
		codec = codec,
		width = shownWidth,
		height = shownHeight,
		frameRate = frameRate.takeIf { it != Format.NO_VALUE.toFloat() }?.toDouble(),
		bitDepth = colorInfo?.lumaBitdepth?.orNull() ?: profileBitDepth(codec),
		range = if (isDolbyVision) VideoRange.DOLBY_VISION else declaredRange ?: TRANSFER_RANGES[colorInfo?.colorTransfer],
		hdrVersion = if (isDolbyVision) codecs?.split('.')?.getOrNull(1)?.toIntOrNull()?.toString() else null,
	)
}

private fun Format.dolbyVisionCodec(): VideoCodec =
	if (codecs.orEmpty().startsWith(DOLBY_VISION_AV1)) VideoCodec.AV1 else VideoCodec.H265

// A profile that holds 10 and 12 bits does not say which one this is.
@OptIn(UnstableApi::class)
private fun Format.profileBitDepth(codec: VideoCodec): Int? {
	val profile: Int? = CodecSpecificDataUtil.getCodecProfileAndLevel(this)?.first
	return PROFILE_MEANINGS[codec]
		?.get(profile)
		?.bitDepths
		?.max()
		?.takeIf { it <= DEEPEST_COMMON }
}

@OptIn(UnstableApi::class)
private fun Format.soundFacts(): SoundFacts =
	SoundFacts(
		codec = soundCodecOf(MimeTypes.getAudioMediaMimeType(codecs) ?: sampleMimeType),
		channels = channelCount.orNull(),
		sampleRateHz = sampleRate.orNull(),
	)
