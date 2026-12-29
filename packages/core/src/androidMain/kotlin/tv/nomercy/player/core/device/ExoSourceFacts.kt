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
import tv.nomercy.player.core.media.QualityDescriptor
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

/** The range the playlist gives [format]: an HDR and an SDR variant can have the same height. */
@OptIn(UnstableApi::class)
internal fun List<QualityDescriptor>.rangeOf(format: Format): VideoRange? {
	val bitrate: Int = format.averageBitrate.orNull() ?: format.peakBitrate
	val sameHeight: List<QualityDescriptor> = filter { it.height == format.height }
	return (sameHeight.firstOrNull { it.bitrate == bitrate } ?: sameHeight.firstOrNull())?.dynamicRange?.toVideoRange()
}

private data class NamedSound(
	val codec: SoundCodec,
	/** Two when ExoPlayer has one type for both. */
	val versions: Set<String>,
)

// Plain DTS is not here: ExoPlayer also calls DTS-HD in a TS file and DTS Express in an MKV file that.
private val NAMED_SOUNDS: Map<String, NamedSound> =
	mapOf(
		MimeTypes.AUDIO_DTS_HD to NamedSound(SoundCodec.DTS, setOf("hra", "hd_ma")),
		MimeTypes.AUDIO_DTS_X to NamedSound(SoundCodec.DTS, setOf("x")),
		MimeTypes.AUDIO_E_AC3_JOC to NamedSound(SoundCodec.EAC3, setOf("joc")),
	)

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
	val profile: ProfileMeaning? = profileMeaning(codec)
	return VideoFacts(
		codec = codec,
		width = shownWidth,
		height = shownHeight,
		frameRate = frameRate.takeIf { it != Format.NO_VALUE.toFloat() }?.toDouble(),
		bitDepth = colorInfo?.lumaBitdepth?.orNull() ?: profile?.commonBitDepth(),
		range = if (isDolbyVision) VideoRange.DOLBY_VISION else declaredRange ?: TRANSFER_RANGES[colorInfo?.colorTransfer],
		chroma = if (isDolbyVision) Chroma.YUV420 else chromaOf(codec, profile),
		hdrVersion = dolbyVisionVersion().takeIf { isDolbyVision },
	)
}

private fun Format.dolbyVisionVersion(): String? =
	codecs
		?.split('.')
		?.getOrNull(1)
		?.toIntOrNull()
		?.toString()

private fun Format.dolbyVisionCodec(): VideoCodec =
	if (codecs.orEmpty().startsWith(DOLBY_VISION_AV1)) VideoCodec.AV1 else VideoCodec.H265

@OptIn(UnstableApi::class)
private fun Format.profileMeaning(codec: VideoCodec): ProfileMeaning? =
	PROFILE_MEANINGS[codec]?.get(CodecSpecificDataUtil.getCodecProfileAndLevel(this)?.first)

// A profile that holds 10 and 12 bits does not say which one this is.
private fun ProfileMeaning.commonBitDepth(): Int? = bitDepths.max().takeIf { it <= DEEPEST_COMMON }

/** Null when the profile holds more than one kind, or when it is not known. */
private fun chromaOf(
	codec: VideoCodec,
	profile: ProfileMeaning?,
): Chroma? = if (codec in EIGHT_BIT_CODECS) Chroma.YUV420 else profile?.chroma?.singleOrNull()

@OptIn(UnstableApi::class)
private fun Format.soundMimeTypes(): List<String> =
	listOfNotNull(sampleMimeType, MimeTypes.getAudioMediaMimeType(codecs))

/** The versions this track can be, as far as ExoPlayer names them. Empty: it names none. */
internal fun Format.soundVersions(): Set<String> =
	soundMimeTypes().firstNotNullOfOrNull(NAMED_SOUNDS::get)?.versions.orEmpty()

@OptIn(UnstableApi::class)
private fun Format.soundFacts(): SoundFacts =
	SoundFacts(
		codec =
			soundMimeTypes().firstNotNullOfOrNull(NAMED_SOUNDS::get)?.codec
				?: soundCodecOf(MimeTypes.getAudioMediaMimeType(codecs) ?: sampleMimeType),
		channels = channelCount.orNull(),
		version = soundVersions().singleOrNull(),
		sampleRateHz = sampleRate.orNull(),
	)
