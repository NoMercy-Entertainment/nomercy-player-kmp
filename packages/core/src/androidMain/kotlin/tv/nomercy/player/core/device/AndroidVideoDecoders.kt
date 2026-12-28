// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import android.graphics.Point
import android.media.MediaCodecInfo.CodecProfileLevel
import android.media.MediaCodecInfo.VideoCapabilities
import androidx.annotation.OptIn
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import tv.nomercy.player.core.ports.engines.MpvVideoEngineProvider
import kotlin.math.floor

/** The decoders ExoPlayer picks from for this type, in its own order. */
@OptIn(UnstableApi::class)
internal fun platformDecoders(mime: String): HostAnswer<List<MediaCodecInfo>> =
	try {
		val found: List<MediaCodecInfo> = MediaCodecUtil.getDecoderInfos(mime, false, false)
		HostAnswer.Known(found, Proof.Asked("decoders for $mime", found.map(MediaCodecInfo::name).namesOr(NONE)))
	} catch (failure: MediaCodecUtil.DecoderQueryException) {
		HostAnswer.NotKnown(ReasonCode.SYSTEM_NO_ANSWER, Proof.Asked("decoders for $mime", failure.toString()))
	}

/** An answer for a value the platform may leave out. */
internal fun <Value : Any> answerOf(
	question: String,
	value: Value?,
): HostAnswer<Value> =
	if (value == null) {
		HostAnswer.NotKnown(ReasonCode.SYSTEM_NO_ANSWER, Proof.Asked(question, "no answer"))
	} else {
		HostAnswer.Known(value, Proof.Asked(question, value.toString()))
	}

private val VIDEO_MIME_TYPES: Map<VideoCodec, String> =
	mapOf(
		VideoCodec.H264 to MimeTypes.VIDEO_H264,
		VideoCodec.H265 to MimeTypes.VIDEO_H265,
		VideoCodec.AV1 to MimeTypes.VIDEO_AV1,
		VideoCodec.VP9 to MimeTypes.VIDEO_VP9,
		VideoCodec.VP8 to MimeTypes.VIDEO_VP8,
		VideoCodec.VVC to "video/vvc",
		VideoCodec.MPEG2 to MimeTypes.VIDEO_MPEG2,
		VideoCodec.VC1 to MimeTypes.VIDEO_VC1,
		VideoCodec.MPEG4 to MimeTypes.VIDEO_MP4V,
		VideoCodec.H263 to MimeTypes.VIDEO_H263,
		VideoCodec.PRORES to "video/prores",
	)

/** The video decoders of this device, and libmpv for the one kind of file that is sent to it. */
@OptIn(UnstableApi::class)
internal class AndroidVideoDecoders(
	private val hasSoftwareEngine: () -> Boolean = MpvVideoEngineProvider::isAvailable,
) : VideoDecoderHost {
	override fun decoders(codec: VideoCodec): HostAnswer<List<VideoDecoderFacts>> {
		val mime: String = VIDEO_MIME_TYPES[codec] ?: return HostAnswer.NotKnown(ReasonCode.SYSTEM_NO_ANSWER)
		val dolbyVision: HostAnswer<Set<String>> = dolbyVisionVersions(codec)
		return platformDecoders(mime).map { found ->
			val decoders: List<VideoDecoderFacts> = found.map { decoder -> factsOf(codec, decoder, dolbyVision) }
			val lacksTenBits: Boolean = codec == VideoCodec.H264 && decoders.none(::opensTenBits)
			if (lacksTenBits && hasSoftwareEngine()) decoders + SOFTWARE_HIGH_10 else decoders
		}
	}

	private fun opensTenBits(decoder: VideoDecoderFacts): Boolean =
		decoder.bitDepths.let { depths -> depths is HostAnswer.Known && TEN_BITS in depths.value }

	private fun dolbyVisionVersions(codec: VideoCodec): HostAnswer<Set<String>> {
		val versions: Map<Int, Set<String>> = DOLBY_VISION_VERSIONS[codec].orEmpty()
		return platformDecoders(MimeTypes.VIDEO_DOLBY_VISION).map { found ->
			found
				.flatMap { decoder -> decoder.profileLevels.asList() }
				.flatMap { level -> versions[level.profile].orEmpty() }
				.toSet() + DOLBY_VISION_BASE_VERSIONS[codec].orEmpty()
		}
	}

	private fun factsOf(
		codec: VideoCodec,
		decoder: MediaCodecInfo,
		dolbyVision: HostAnswer<Set<String>>,
	): VideoDecoderFacts {
		val listed: List<CodecProfileLevel> = decoder.profileLevels.asList()
		val opened: List<ProfileMeaning> =
			listed.mapNotNull { level -> PROFILE_MEANINGS[codec]?.get(level.profile) }
		val video: VideoCapabilities? = decoder.capabilities?.videoCapabilities
		val isFixed: Boolean = codec in EIGHT_BIT_CODECS

		fun <Value> opens(read: (ProfileMeaning) -> Set<Value>): HostAnswer<Set<Value>> =
			answerOf(PROFILE_QUESTION, opened.flatMapTo(linkedSetOf(), read).takeIf { it.isNotEmpty() })

		return VideoDecoderFacts(
			name = decoder.name,
			isChip = answerOf("isHardwareAccelerated", decoder.hardwareAccelerated),
			profiles = opens(ProfileMeaning::names),
			bitDepths = if (isFixed) FIXED_BIT_DEPTH else opens(ProfileMeaning::bitDepths),
			chroma = if (isFixed) FIXED_CHROMA else opens(ProfileMeaning::chroma),
			hdrVersions = dolbyVision,
			maxLevel = answerOf(PROFILE_QUESTION, highestLevel(codec, listed.map(CodecProfileLevel::level))),
			maxBitrate = answerOf("bitrateRange", video?.bitrateRange?.upper),
			playsInterlaced = HostAnswer.NotKnown(ReasonCode.SYSTEM_NO_ANSWER),
			limits = PlatformPictureLimits(decoder, video),
		)
	}

	private companion object {
		const val PROFILE_QUESTION = "profileLevels"
		const val TEN_BITS = 10
		val BY_DEFINITION = Proof.Asked("the codec itself", "8 bits, 4:2:0")
		val FIXED_BIT_DEPTH: HostAnswer<Set<Int>> = HostAnswer.Known(setOf(8), BY_DEFINITION)
		val FIXED_CHROMA: HostAnswer<Set<Chroma>> = HostAnswer.Known(setOf(Chroma.YUV420), BY_DEFINITION)
	}
}

/** The size and speed of one platform decoder, asked the way ExoPlayer asks them. */
@OptIn(UnstableApi::class)
private class PlatformPictureLimits(
	private val decoder: MediaCodecInfo,
	private val video: VideoCapabilities?,
) : PictureLimits {
	override fun longestSide(isPortrait: Boolean): HostAnswer<Int> =
		if (isPortrait) {
			answerOf("supportedHeights", video?.supportedHeights?.upper)
		} else {
			answerOf("supportedWidths", video?.supportedWidths?.upper)
		}

	override fun frameRate(): HostAnswer<Double> =
		answerOf("supportedFrameRates", video?.supportedFrameRates?.upper?.toDouble())

	override fun pace(
		width: Int,
		height: Int,
		frameRate: Double,
	): HostAnswer<DecoderPace> {
		val pace: DecoderPace? =
			video?.let { capabilities ->
				// ExoPlayer's own check reads the performance points and drops the ones that are known to be wrong.
				val isPromised: Boolean = decoder.isVideoSizeAndRateSupportedV21(width, height, frameRate)
				when {
					isPromised && !isMeasuredSlower(capabilities, width, height, frameRate) -> DecoderPace.SMOOTH
					isPromised || opens(capabilities, width, height, frameRate) -> DecoderPace.MAY_STUTTER
					else -> DecoderPace.TOO_MUCH
				}
			}
		return answerOf("${width}x$height at $frameRate", pace)
	}

	private fun isMeasuredSlower(
		capabilities: VideoCapabilities,
		width: Int,
		height: Int,
		frameRate: Double,
	): Boolean {
		if (!capabilities.isSizeSupported(width, height)) return false
		val fastest: Double = capabilities.getAchievableFrameRatesFor(width, height)?.upper ?: return false
		return fastest < floor(frameRate)
	}

	private fun opens(
		capabilities: VideoCapabilities,
		width: Int,
		height: Int,
		frameRate: Double,
	): Boolean {
		val aligned: Point = decoder.alignVideoSizeV21(width, height) ?: Point(width, height)
		return capabilities.areSizeAndRateSupported(aligned.x, aligned.y, floor(frameRate))
	}
}

private val FFMPEG = Proof.Asked("libmpv", "installed; gets H.264 High 10 only")

/** ffmpeg has no size limit of its own; how fast it is on this chip is not known. */
private val SOFTWARE_HIGH_10 =
	VideoDecoderFacts(
		name = "libmpv",
		isChip = HostAnswer.Known(false, FFMPEG),
		profiles = HostAnswer.Known(setOf("high10"), FFMPEG),
		bitDepths = HostAnswer.Known(setOf(10), FFMPEG),
		chroma = HostAnswer.Known(setOf(Chroma.YUV420), FFMPEG),
		hdrVersions = HostAnswer.Known(emptySet(), FFMPEG),
		maxLevel = HostAnswer.Known(Double.MAX_VALUE, FFMPEG),
		maxBitrate = HostAnswer.Known(Int.MAX_VALUE, FFMPEG),
		playsInterlaced = HostAnswer.Known(true, FFMPEG),
		limits =
			object : PictureLimits {
				override fun longestSide(isPortrait: Boolean): HostAnswer<Int> = HostAnswer.Known(Int.MAX_VALUE, FFMPEG)

				override fun frameRate(): HostAnswer<Double> = HostAnswer.Known(Double.MAX_VALUE, FFMPEG)

				override fun pace(
					width: Int,
					height: Int,
					frameRate: Double,
				): HostAnswer<DecoderPace> = HostAnswer.NotKnown(ReasonCode.SYSTEM_NO_ANSWER, FFMPEG)
			},
	)
