// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioProfile
import android.os.PowerManager
import android.view.Display
import android.view.Display.HdrCapabilities
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.AudioDeviceInfoBuilder
import org.robolectric.shadows.AudioProfileBuilder

/** One source on one device, and the reason Android has to give for [part]. */
internal class ReasonCase(
	val reason: ReasonCode,
	val part: Part,
	val source: SourceVersion,
	val judgeOf: (DeviceHost) -> SourceJudge = { host -> SourceJudge(host) },
	val prepare: (Context) -> Unit = {},
) {
	override fun toString(): String = reason.id
}

private val FILM = VideoFacts(VideoCodec.H264, 1920, 1080, frameRate = 24.0, bitDepth = 8, range = VideoRange.SDR)
private val HDR_FILM = FILM.copy(codec = VideoCodec.H265, bitDepth = 10, range = VideoRange.HDR10)
private val LARGE_FILM = HDR_FILM.copy(width = 3840, height = 2160)
private val STEREO = SoundFacts(SoundCodec.AAC, channels = 2, sampleRateHz = 48_000)
private val SURROUND = SoundFacts(SoundCodec.EAC3, channels = 6)

private const val FILM_BITRATE = 8_000_000

private fun file(
	video: VideoFacts = FILM,
	sound: SoundFacts = STEREO,
	container: SourceContainer = SourceContainer.MP4,
) = SourceVersion("film", "https://example.com/film", container, FILM_BITRATE, video, listOf(sound))

private fun picture(
	reason: ReasonCode,
	video: VideoFacts,
	prepare: (Context) -> Unit = {},
) = ReasonCase(reason, Part.VIDEO_DECODER, file(video), prepare = prepare)

private fun screen(
	reason: ReasonCode,
	range: VideoRange,
	vararg shown: Int,
) = ReasonCase(reason, Part.SCREEN, file(HDR_FILM.copy(range = range))) { context ->
	val display: Display = context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
	shadowOf(display).setDisplayHdrCapabilities(Display.DEFAULT_DISPLAY, 1000f, 400f, 0.1f, *shown)
}

private fun soundDecoder(
	reason: ReasonCode,
	sound: SoundFacts,
) = ReasonCase(reason, Part.SOUND_DECODER, file(sound = sound))

private fun output(
	reason: ReasonCode,
	sound: SoundFacts,
	prepare: (Context) -> Unit = {},
) = ReasonCase(reason, Part.SOUND_OUTPUT, file(sound = sound), prepare = prepare)

private fun line(
	reason: ReasonCode,
	measured: Int?,
) = ReasonCase(
	reason,
	Part.LINE,
	file(),
	judgeOf = { host -> SourceJudge(host, PlaybackWishes(lineBitrate = measured)) },
)

private fun measured(
	reason: ReasonCode,
	part: Part,
): ReasonCase {
	val failure = MeasuredFailure("film", reason, atSeconds = 312.0)
	return ReasonCase(reason, part, file(), judgeOf = { host -> SourceJudge(host, failures = listOf(failure)) })
}

private fun power(context: Context) = shadowOf(context.getSystemService(PowerManager::class.java))

private fun audio(context: Context): AudioManager = context.getSystemService(AudioManager::class.java)

private fun fillTheMemory(context: Context) {
	val full = ActivityManager.MemoryInfo()
	full.lowMemory = true
	shadowOf(context.getSystemService(ActivityManager::class.java)).setMemoryInfo(full)
}

private fun turnIntoATv(context: Context) =
	shadowOf(context.packageManager).setSystemFeature(PackageManager.FEATURE_LEANBACK, true)

private fun turnSurroundOff(context: Context) {
	Shadow.extract<MixingAudio>(audio(context)).surroundMode = AudioManager.ENCODED_SURROUND_OUTPUT_NEVER
}

/** The receiver on HDMI takes E-AC-3 at 48 kHz only. */
private fun connectTheReceiver(context: Context) {
	val profile: AudioProfile =
		AudioProfileBuilder
			.newBuilder()
			.setFormat(AudioFormat.ENCODING_E_AC3)
			.setSamplingRates(intArrayOf(48_000))
			.setChannelMasks(intArrayOf(AudioFormat.CHANNEL_OUT_5POINT1))
			.setChannelIndexMasks(intArrayOf())
			.setEncapsulationType(AudioProfile.AUDIO_ENCAPSULATION_TYPE_NONE)
			.build()
	val hdmi: AudioDeviceInfo =
		AudioDeviceInfoBuilder
			.newBuilder()
			.setType(AudioDeviceInfo.TYPE_HDMI)
			.setProfiles(listOf(profile))
			.build()
	shadowOf(audio(context)).addOutputDeviceWithDirectProfiles(hdmi)
}

private val CONTAINER_CASES: List<ReasonCase> =
	listOf(
		ReasonCase(ReasonCode.SYSTEM_SAYS_YES, Part.CONTAINER, file()),
		ReasonCase(ReasonCode.CONTAINER_UNSUPPORTED, Part.CONTAINER, file(container = SourceContainer.M2TS)),
		ReasonCase(
			ReasonCode.CONTAINER_CODEC_PAIR_UNSUPPORTED,
			Part.CONTAINER,
			file(FILM.copy(codec = VideoCodec.AV1), container = SourceContainer.HLS_TS),
		),
	)

private val PICTURE_CASES: List<ReasonCase> =
	listOf(
		picture(ReasonCode.SYSTEM_SAYS_SMOOTH, FILM),
		picture(ReasonCode.NO_DECODER_CHIP, FILM.copy(codec = VideoCodec.AV1)),
		picture(ReasonCode.SOURCE_VALUE_MISSING, FILM.copy(frameRate = null)),
		picture(ReasonCode.VIDEO_CODEC_MISSING, FILM.copy(codec = VideoCodec.VP9)),
		picture(ReasonCode.VIDEO_BIT_DEPTH_UNSUPPORTED, FILM.copy(bitDepth = 10)),
		picture(ReasonCode.VIDEO_CHROMA_UNSUPPORTED, FILM.copy(chroma = Chroma.YUV444)),
		picture(
			ReasonCode.VIDEO_HDR_FORMAT_UNSUPPORTED,
			HDR_FILM.copy(range = VideoRange.DOLBY_VISION, hdrVersion = "7"),
		),
		picture(ReasonCode.VIDEO_SIZE_UNSUPPORTED, FILM.copy(width = 3840, height = 2160)),
		picture(ReasonCode.VIDEO_FRAME_RATE_UNSUPPORTED, FILM.copy(width = 320, height = 240, frameRate = 1000.0)),
		picture(ReasonCode.VIDEO_COMBINATION_UNSUPPORTED, FILM.copy(frameRate = 60.0)),
		picture(ReasonCode.VIDEO_BITRATE_UNSUPPORTED, FILM.copy(bitrate = 400_000_000)),
		picture(ReasonCode.VIDEO_PROFILE_UNSUPPORTED, FILM.copy(profile = "Extended")),
		picture(ReasonCode.VIDEO_LEVEL_UNSUPPORTED, FILM.copy(level = "5.1")),
		picture(ReasonCode.DEVICE_HOT, LARGE_FILM) { context ->
			power(context).setCurrentThermalStatus(PowerManager.THERMAL_STATUS_SEVERE)
		},
		picture(ReasonCode.POWER_SAVING, LARGE_FILM) { context -> power(context).setIsPowerSaveMode(true) },
		picture(ReasonCode.LOW_MEMORY, LARGE_FILM, ::fillTheMemory),
	)

private val SCREEN_CASES: List<ReasonCase> =
	listOf(
		screen(ReasonCode.SCREEN_SHOWS_RANGE, VideoRange.HDR10, HdrCapabilities.HDR_TYPE_HDR10),
		screen(ReasonCode.SCREEN_SHOWS_BASE_RANGE, VideoRange.HDR10_PLUS, HdrCapabilities.HDR_TYPE_HDR10),
		screen(ReasonCode.SCREEN_RANGE_MAPPED, VideoRange.HDR10),
		screen(ReasonCode.SYSTEM_NO_ANSWER, VideoRange.HLG, HdrCapabilities.HDR_TYPE_HDR10),
	)

private val SOUND_CASES: List<ReasonCase> =
	listOf(
		soundDecoder(ReasonCode.SOUND_CODEC_MISSING, SURROUND),
		soundDecoder(ReasonCode.SOUND_VERSION_UNSUPPORTED, SoundFacts(SoundCodec.DTS, channels = 6, version = "hd_ma")),
		soundDecoder(ReasonCode.SOUND_CHANNELS_UNSUPPORTED, SoundFacts(SoundCodec.MP3, channels = 6)),
		soundDecoder(
			ReasonCode.SOUND_SAMPLE_RATE_UNSUPPORTED,
			SoundFacts(SoundCodec.MP3, channels = 2, sampleRateHz = 192_000),
		),
		output(ReasonCode.OUTPUT_PLAYS, STEREO),
		output(ReasonCode.OUTPUT_RESAMPLED, STEREO.copy(sampleRateHz = 44_100)),
		output(ReasonCode.OUTPUT_DOWNMIXED, STEREO.copy(channels = 8), ::turnIntoATv),
		output(ReasonCode.OUTPUT_PASSTHROUGH, SURROUND),
		output(ReasonCode.OUTPUT_PASSTHROUGH_UNSUPPORTED, SURROUND.copy(codec = SoundCodec.TRUEHD)),
		output(ReasonCode.OUTPUT_CHANNELS_UNSUPPORTED, SURROUND.copy(channels = 8)),
		output(ReasonCode.OUTPUT_SAMPLE_RATE_UNSUPPORTED, SURROUND.copy(sampleRateHz = 44_100), ::connectTheReceiver),
		output(ReasonCode.SOUND_COMBINATION_UNSUPPORTED, SURROUND.copy(channels = 2)),
		output(ReasonCode.TURNED_OFF_BY_USER, SURROUND, ::turnSurroundOff),
		output(ReasonCode.OUTPUT_IN_USE, STEREO) { context -> audio(context).mode = AudioManager.MODE_IN_CALL },
	)

private val PLAYBACK_CASES: List<ReasonCase> =
	listOf(
		line(ReasonCode.LINE_NOT_MEASURED, measured = null),
		line(ReasonCode.LINE_FITS, measured = FILM_BITRATE),
		line(ReasonCode.LINE_TOO_SLOW, measured = FILM_BITRATE - 1),
		measured(ReasonCode.MEASURED_DECODE_ERROR, Part.VIDEO_DECODER),
		measured(ReasonCode.MEASURED_BLACK_PICTURE, Part.VIDEO_DECODER),
		measured(ReasonCode.MEASURED_NO_SOUND, Part.SOUND_OUTPUT),
		measured(ReasonCode.MEASURED_DROPPED_FRAMES, Part.VIDEO_DECODER),
	)

internal val REASON_CASES: List<ReasonCase> =
	CONTAINER_CASES + PICTURE_CASES + SCREEN_CASES + SOUND_CASES + PLAYBACK_CASES

/** Android gives these too, but the test needs its own device: see [AndroidOwnDeviceReasonsTest]. */
internal val REASONS_WITH_THEIR_OWN_DEVICE: Set<ReasonCode> =
	setOf(ReasonCode.SYSTEM_SAYS_ROUGH, ReasonCode.OUTPUT_BIT_PERFECT)

private const val FROM_A_NEWER_MAKER = "read from a newer server; this host names every property it refuses"
private const val NO_RECORD = "the player remembers only what went wrong"

/** The verdicts Android can never give, and why. */
internal val REASONS_ANDROID_NEVER_GIVES: Map<ReasonCode, String> =
	mapOf(
		ReasonCode.DEVICE_BUSY to "Android tells no app how busy the processor is",
		ReasonCode.VIDEO_INTERLACED_UNSUPPORTED to "no decoder tells whether it plays interlaced video",
		ReasonCode.SOUND_BIT_DEPTH_UNSUPPORTED to "no sound decoder tells its bit depth",
		ReasonCode.SCREEN_NO_HDR to "a screen without HDR shows HDR in normal color",
		ReasonCode.SCREEN_HDR_FORMAT_UNSUPPORTED to "nobody tells what a screen does with another kind of HDR",
		ReasonCode.VIDEO_PROPERTY_UNSUPPORTED to FROM_A_NEWER_MAKER,
		ReasonCode.SCREEN_PROPERTY_UNSUPPORTED to FROM_A_NEWER_MAKER,
		ReasonCode.SOUND_PROPERTY_UNSUPPORTED to FROM_A_NEWER_MAKER,
		ReasonCode.OUTPUT_PROPERTY_UNSUPPORTED to FROM_A_NEWER_MAKER,
		ReasonCode.DECODERS_IN_USE to "only making a decoder shows that it is taken; no question before playback does",
		ReasonCode.SCREEN_HDCP_MISSING to
			"only a protected picture that is refused shows it; no question before playback does",
		ReasonCode.MEASURED_SMOOTH to NO_RECORD,
		ReasonCode.SYSTEM_UNRELIABLE to "the platform does not mark its own answers as wrong",
	)

/** Faults come in an error, never in a verdict about the device. */
internal val FAULTS: Set<ReasonCode> =
	setOf(
		ReasonCode.NETWORK_UNREACHABLE,
		ReasonCode.SOURCE_MISSING,
		ReasonCode.SOURCE_CORRUPT,
		ReasonCode.SOURCE_PROTECTED,
		ReasonCode.ACCESS_DENIED,
		ReasonCode.SERVER_ERROR,
		ReasonCode.SERVER_BUSY,
		ReasonCode.SERVER_CANNOT_MAKE,
		ReasonCode.OFFER_STALE,
		ReasonCode.STOPPED_BY_USER,
		ReasonCode.ENGINE_FAILED,
		ReasonCode.UNEXPLAINED_ERROR,
		ReasonCode.NOTHING_LEFT,
	)
