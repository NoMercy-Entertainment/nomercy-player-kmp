// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

private val HLS: List<SourceContainer> = listOf(SourceContainer.HLS_TS, SourceContainer.HLS_FMP4)

private val CONTAINERS_BY_TYPE: Map<String, List<SourceContainer>> =
	mapOf(
		"application/vnd.apple.mpegurl" to HLS,
		"application/x-mpegurl" to HLS,
		"video/mp4" to listOf(SourceContainer.MP4),
		"video/quicktime" to listOf(SourceContainer.MOV),
		"audio/mp4" to listOf(SourceContainer.M4A),
		"audio/x-m4a" to listOf(SourceContainer.M4A),
		"video/mp2t" to listOf(SourceContainer.TS),
		"audio/mpeg" to listOf(SourceContainer.MP3),
		"audio/flac" to listOf(SourceContainer.FLAC),
		"audio/wav" to listOf(SourceContainer.WAV),
		"audio/x-wav" to listOf(SourceContainer.WAV),
	)

// The containers whose codecs the MIME question can be asked for, as the MP4 boxes they carry.
private val ASKED_AS_MP4: Set<SourceContainer> =
	setOf(SourceContainer.HLS_TS, SourceContainer.HLS_FMP4, SourceContainer.MP4, SourceContainer.M4A)

// HLS carries these only in fragmented MP4, and the MIME question cannot tell the two apart.
private val NOT_IN_TRANSPORT_STREAM: Set<VideoCodec> = setOf(VideoCodec.H265, VideoCodec.AV1)

internal class AppleContainers(
	private val system: AppleSystem,
) : ContainerHost {
	override fun containers(): HostAnswer<List<SourceContainer>> {
		val types: List<String> = system.containerTypes().map(String::lowercase)
		val opened: List<SourceContainer> = types.flatMap { CONTAINERS_BY_TYPE[it].orEmpty() }.distinct()
		if (opened.isEmpty()) return HostAnswer.NotKnown(ReasonCode.SYSTEM_NO_ANSWER)
		return HostAnswer.Known(opened, Proof.Asked("audiovisualMIMETypes", opened.joinToString { it.id }))
	}

	override fun reads(
		container: SourceContainer,
		video: VideoCodec?,
		sound: SoundCodec?,
	): HostAnswer<Boolean> {
		if (container == SourceContainer.HLS_TS && video in NOT_IN_TRANSPORT_STREAM) {
			return HostAnswer.NotKnown(ReasonCode.SYSTEM_UNRELIABLE)
		}
		val question: String =
			pairQuestion(container, video, sound) ?: return HostAnswer.NotKnown(ReasonCode.SYSTEM_NO_ANSWER)
		val isRead: Boolean = system.plays(question)
		return HostAnswer.Known(isRead, Proof.Asked(question, "$isRead"))
	}

	private fun pairQuestion(
		container: SourceContainer,
		video: VideoCodec?,
		sound: SoundCodec?,
	): String? {
		val videoCodecs: String? = video?.let { APPLE_VIDEO_QUESTIONS[it]?.profiles?.first()?.codecs }
		val soundCodecs: String? = sound?.let { APPLE_SOUND_QUESTIONS[it]?.let(::codecsOf) }
		val isUnasked: Boolean = (video != null && videoCodecs == null) || (sound != null && soundCodecs == null)
		val codecs: String = listOfNotNull(videoCodecs, soundCodecs).joinToString()
		val isAskable: Boolean = container in ASKED_AS_MP4 && !isUnasked && codecs.isNotEmpty()
		return "video/mp4; codecs=\"$codecs\"".takeIf { isAskable }
	}

	/** Null for a sound whose question names no codec, such as MP3. */
	private fun codecsOf(question: String): String? =
		question.substringAfter("codecs=\"", "").substringBefore('"').ifEmpty { null }
}
