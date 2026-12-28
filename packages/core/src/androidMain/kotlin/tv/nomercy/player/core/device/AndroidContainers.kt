// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import tv.nomercy.player.core.device.SoundCodec.AAC
import tv.nomercy.player.core.device.SoundCodec.AC3
import tv.nomercy.player.core.device.SoundCodec.AC4
import tv.nomercy.player.core.device.SoundCodec.ALAC
import tv.nomercy.player.core.device.SoundCodec.DTS
import tv.nomercy.player.core.device.SoundCodec.EAC3
import tv.nomercy.player.core.device.SoundCodec.IAMF
import tv.nomercy.player.core.device.SoundCodec.MP2
import tv.nomercy.player.core.device.SoundCodec.MPEGH
import tv.nomercy.player.core.device.SoundCodec.OPUS
import tv.nomercy.player.core.device.SoundCodec.PCM
import tv.nomercy.player.core.device.SoundCodec.TRUEHD
import tv.nomercy.player.core.device.SoundCodec.VORBIS
import tv.nomercy.player.core.device.VideoCodec.AV1
import tv.nomercy.player.core.device.VideoCodec.H263
import tv.nomercy.player.core.device.VideoCodec.H264
import tv.nomercy.player.core.device.VideoCodec.H265
import tv.nomercy.player.core.device.VideoCodec.MPEG2
import tv.nomercy.player.core.device.VideoCodec.MPEG4
import tv.nomercy.player.core.device.VideoCodec.VC1
import tv.nomercy.player.core.device.VideoCodec.VP8
import tv.nomercy.player.core.device.VideoCodec.VP9

/** The codecs that one Media3 1.9 extractor reads out of its container. */
private data class ContainerContent(
	val video: Set<VideoCodec>,
	val sound: Set<SoundCodec>,
)

private val TS_CONTENT =
	ContainerContent(
		video = setOf(H264, H265, MPEG2, MPEG4, H263),
		sound = setOf(AAC, AC3, EAC3, AC4, DTS, SoundCodec.MP3, MP2, MPEGH),
	)

private val LARGE_FILE_VIDEO: Set<VideoCodec> = setOf(H264, H265, AV1, VP9, VP8, MPEG2, MPEG4, H263, VC1)

private val LARGE_FILE_SOUND: Set<SoundCodec> =
	setOf(AAC, AC3, EAC3, DTS, SoundCodec.FLAC, SoundCodec.MP3, MP2, OPUS, PCM, TRUEHD, VORBIS)

private val MP4_CONTENT = ContainerContent(LARGE_FILE_VIDEO, LARGE_FILE_SOUND + setOf(AC4, ALAC, IAMF, MPEGH))
private val MATROSKA_CONTENT = ContainerContent(LARGE_FILE_VIDEO, LARGE_FILE_SOUND)

private fun soundOnly(vararg codecs: SoundCodec) = ContainerContent(emptySet(), codecs.toSet())

/** What ExoPlayer opens. M2TS (192-byte packets) and ASF have no extractor. */
private val CONTENTS: Map<SourceContainer, ContainerContent> =
	mapOf(
		SourceContainer.HLS_TS to TS_CONTENT,
		SourceContainer.HLS_FMP4 to MP4_CONTENT,
		SourceContainer.DASH to MP4_CONTENT,
		SourceContainer.MP4 to MP4_CONTENT,
		SourceContainer.MOV to MP4_CONTENT,
		SourceContainer.M4A to MP4_CONTENT,
		SourceContainer.MKV to MATROSKA_CONTENT,
		SourceContainer.WEBM to MATROSKA_CONTENT,
		SourceContainer.MKA to MATROSKA_CONTENT,
		SourceContainer.TS to TS_CONTENT,
		SourceContainer.MPEG_PS to ContainerContent(setOf(MPEG2), setOf(AC3, SoundCodec.MP3, MP2)),
		SourceContainer.AVI to ContainerContent(setOf(H264, MPEG4), setOf(AAC, AC3, DTS, SoundCodec.MP3, PCM)),
		SourceContainer.FLV to ContainerContent(setOf(H264), setOf(AAC, SoundCodec.MP3)),
		SourceContainer.OGG to soundOnly(OPUS, VORBIS, SoundCodec.FLAC),
		SourceContainer.MP3 to soundOnly(SoundCodec.MP3, MP2),
		SourceContainer.FLAC to soundOnly(SoundCodec.FLAC),
		SourceContainer.WAV to soundOnly(PCM),
	)

private const val DASH_SOURCE: String = "androidx.media3.exoplayer.dash.DashMediaSource\$Factory"

// ExoPlayer finds DASH by this name; the app decides whether the module is in the build.
private fun hasDashModule(): Boolean =
	try {
		Class.forName(DASH_SOURCE, false, ContainerContent::class.java.classLoader)
		true
	} catch (_: ClassNotFoundException) {
		false
	}

/** Which containers ExoPlayer opens, and which codecs it reads out of them. */
internal class AndroidContainers(
	private val hasDash: Boolean = hasDashModule(),
) {
	fun containers(): HostAnswer<List<SourceContainer>> {
		val opened: List<SourceContainer> = CONTENTS.keys.filter { it != SourceContainer.DASH || hasDash }
		return HostAnswer.Known(opened, Proof.Asked("extractors of the player", opened.joinToString { it.id }))
	}

	fun reads(
		container: SourceContainer,
		video: VideoCodec?,
		sound: SoundCodec?,
	): HostAnswer<Boolean> {
		val hasUnnamedCodec: Boolean = video == VideoCodec.OTHER || sound == SoundCodec.OTHER
		val content: ContainerContent? = CONTENTS[container].takeUnless { hasUnnamedCodec }
		val isRead: Boolean? =
			content?.let { (video == null || video in it.video) && (sound == null || sound in it.sound) }
		return answerOf("${container.id} with ${video?.id} and ${sound?.id}", isRead)
	}
}
