// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import android.media.MediaCodecInfo.CodecProfileLevel
import androidx.annotation.OptIn
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo

/** One type to ask the platform for. [versions] are the ones this type stands for; null: the platform says. */
private data class SoundType(
	val mime: String,
	val versions: Set<String>? = null,
)

private val SOUND_TYPES: Map<SoundCodec, List<SoundType>> =
	mapOf(
		SoundCodec.AAC to listOf(SoundType(MimeTypes.AUDIO_AAC)),
		SoundCodec.FLAC to listOf(SoundType(MimeTypes.AUDIO_FLAC)),
		SoundCodec.OPUS to listOf(SoundType(MimeTypes.AUDIO_OPUS)),
		SoundCodec.AC3 to listOf(SoundType(MimeTypes.AUDIO_AC3)),
		// A plain E-AC-3 decoder plays the base layer of object sound; ExoPlayer sends it there.
		SoundCodec.EAC3 to listOf(SoundType(MimeTypes.AUDIO_E_AC3, setOf("joc", "atmos"))),
		SoundCodec.MP3 to listOf(SoundType(MimeTypes.AUDIO_MPEG)),
		SoundCodec.VORBIS to listOf(SoundType(MimeTypes.AUDIO_VORBIS)),
		SoundCodec.TRUEHD to listOf(SoundType(MimeTypes.AUDIO_TRUEHD)),
		SoundCodec.DTS to
			listOf(
				SoundType(MimeTypes.AUDIO_DTS, setOf("core")),
				SoundType(MimeTypes.AUDIO_DTS_HD, setOf("hra", "hd_ma")),
				SoundType(MimeTypes.AUDIO_DTS_X, setOf("x")),
			),
		SoundCodec.ALAC to listOf(SoundType(MimeTypes.AUDIO_ALAC)),
		SoundCodec.PCM to listOf(SoundType(MimeTypes.AUDIO_RAW)),
		SoundCodec.MP2 to listOf(SoundType(MimeTypes.AUDIO_MPEG_L2)),
		SoundCodec.AC4 to listOf(SoundType(MimeTypes.AUDIO_AC4)),
		SoundCodec.MPEGH to listOf(SoundType(MimeTypes.AUDIO_MPEGH_MHA1), SoundType(MimeTypes.AUDIO_MPEGH_MHM1)),
		SoundCodec.IAMF to listOf(SoundType(MimeTypes.AUDIO_IAMF)),
		SoundCodec.WMA to listOf(SoundType("audio/x-ms-wma")),
	)

internal fun soundCodecOf(mime: String?): SoundCodec =
	SOUND_TYPES.entries.firstOrNull { (_, types) -> types.any { it.mime == mime } }?.key ?: SoundCodec.OTHER

private val AAC_VERSIONS: Map<Int, String> =
	mapOf(
		CodecProfileLevel.AACObjectLC to "lc",
		CodecProfileLevel.AACObjectHE to "he",
		CodecProfileLevel.AACObjectHE_PS to "he_v2",
		CodecProfileLevel.AACObjectXHE to "xhe",
	)

/** The sound decoders of this device. */
@OptIn(UnstableApi::class)
internal class AndroidSoundDecoders : SoundDecoderHost {
	override fun decoders(codec: SoundCodec): HostAnswer<List<SoundDecoderFacts>> {
		val types: List<SoundType> = SOUND_TYPES[codec].orEmpty()
		val answers: List<HostAnswer<List<SoundDecoderFacts>>> =
			types.map { type ->
				platformDecoders(type.mime).map { found -> found.map { decoder -> factsOf(codec, type, decoder) } }
			}
		val known = answers.filterIsInstance<HostAnswer.Known<List<SoundDecoderFacts>>>()
		return when {
			known.isEmpty() -> answers.firstOrNull() ?: HostAnswer.NotKnown(ReasonCode.SYSTEM_NO_ANSWER)
			else -> HostAnswer.Known(known.flatMap { it.value }, known.first().proof)
		}
	}

	private fun factsOf(
		codec: SoundCodec,
		type: SoundType,
		decoder: MediaCodecInfo,
	): SoundDecoderFacts {
		val listed: Set<String> =
			if (codec == SoundCodec.AAC) {
				decoder.profileLevels.mapNotNullTo(linkedSetOf()) { level -> AAC_VERSIONS[level.profile] }
			} else {
				emptySet()
			}
		val rates: List<IntRange>? =
			decoder.capabilities
				?.audioCapabilities
				?.supportedSampleRateRanges
				?.map { range -> range.lower..range.upper }
		return SoundDecoderFacts(
			name = decoder.name,
			versions = answerOf("profileLevels", type.versions ?: listed.takeIf { it.isNotEmpty() }),
			// ExoPlayer's check corrects platforms that report one channel for every surround decoder.
			maxChannels =
				answerOf(
					"maxInputChannelCount",
					(MOST_CHANNELS downTo 1).firstOrNull(decoder::isAudioChannelCountSupportedV21),
				),
			sampleRatesHz = answerOf("supportedSampleRateRanges", rates),
			maxBitDepth = HostAnswer.NotKnown(ReasonCode.SYSTEM_NO_ANSWER),
		)
	}

	private companion object {
		/** 22.2, the largest layout a source can name. */
		const val MOST_CHANNELS = 24
	}
}
