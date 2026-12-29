// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

// Generated from the player contract (nomercy-player-conformance, contract/source).
// Do not edit: change the source and run `yarn generate:code`.

package tv.nomercy.player.core.device

/** Why a part of a version plays or not. A closed list, shared with the server and the web player. */
public enum class ReasonCode(
	public val id: String,
) {
	/** Nothing here can decode this kind of video. */
	VIDEO_CODEC_MISSING("video_codec_missing"),

	/** Nothing here can decode this kind of sound. */
	SOUND_CODEC_MISSING("sound_codec_missing"),

	/** The container cannot be read. */
	CONTAINER_UNSUPPORTED("container_unsupported"),

	/** The video profile is one the decoder does not have. */
	VIDEO_PROFILE_UNSUPPORTED("video_profile_unsupported"),

	/** The color sampling of the video cannot be decoded. */
	VIDEO_CHROMA_UNSUPPORTED("video_chroma_unsupported"),

	/** The video uses more bits per color than the decoder takes. */
	VIDEO_BIT_DEPTH_UNSUPPORTED("video_bit_depth_unsupported"),

	/** The decoder does not know this kind of HDR. */
	VIDEO_HDR_FORMAT_UNSUPPORTED("video_hdr_format_unsupported"),

	/** The picture is larger than the decoder takes. */
	VIDEO_SIZE_UNSUPPORTED("video_size_unsupported"),

	/** There are more pictures per second than the decoder takes. */
	VIDEO_FRAME_RATE_UNSUPPORTED("video_frame_rate_unsupported"),

	/** The video level is above what the decoder takes. */
	VIDEO_LEVEL_UNSUPPORTED("video_level_unsupported"),

	/** The video carries more data per second than the decoder takes. */
	VIDEO_BITRATE_UNSUPPORTED("video_bitrate_unsupported"),

	/** The decoder cannot play interlaced video. */
	VIDEO_INTERLACED_UNSUPPORTED("video_interlaced_unsupported"),

	/** The screen has no HDR. */
	SCREEN_NO_HDR("screen_no_hdr"),

	/** The screen does not show this kind of HDR. */
	SCREEN_HDR_FORMAT_UNSUPPORTED("screen_hdr_format_unsupported"),

	/** This version of the sound format cannot be decoded. */
	SOUND_VERSION_UNSUPPORTED("sound_version_unsupported"),

	/** The sound has more channels than the decoder takes. */
	SOUND_CHANNELS_UNSUPPORTED("sound_channels_unsupported"),

	/** The decoder does not take this sample rate. */
	SOUND_SAMPLE_RATE_UNSUPPORTED("sound_sample_rate_unsupported"),

	/** The decoder does not take this many bits per sample. */
	SOUND_BIT_DEPTH_UNSUPPORTED("sound_bit_depth_unsupported"),

	/** The output cannot take this sound untouched. */
	OUTPUT_PASSTHROUGH_UNSUPPORTED("output_passthrough_unsupported"),

	/** The output has fewer channels than the sound needs. */
	OUTPUT_CHANNELS_UNSUPPORTED("output_channels_unsupported"),

	/** The output does not take this sample rate. */
	OUTPUT_SAMPLE_RATE_UNSUPPORTED("output_sample_rate_unsupported"),

	/** The video decoder refuses a property not listed here. */
	VIDEO_PROPERTY_UNSUPPORTED("video_property_unsupported"),

	/** The screen refuses a property not listed here. */
	SCREEN_PROPERTY_UNSUPPORTED("screen_property_unsupported"),

	/** The sound decoder refuses a property not listed here. */
	SOUND_PROPERTY_UNSUPPORTED("sound_property_unsupported"),

	/** The sound output refuses a property not listed here. */
	OUTPUT_PROPERTY_UNSUPPORTED("output_property_unsupported"),

	/** This codec cannot be played inside this container. */
	CONTAINER_CODEC_PAIR_UNSUPPORTED("container_codec_pair_unsupported"),

	/** Each video property works alone, not all of them together. */
	VIDEO_COMBINATION_UNSUPPORTED("video_combination_unsupported"),

	/** Each sound property works alone, not all of them together. */
	SOUND_COMBINATION_UNSUPPORTED("sound_combination_unsupported"),

	/** Playing it here ended in a decode error. */
	MEASURED_DECODE_ERROR("measured_decode_error"),

	/** Playing it here showed a black picture. */
	MEASURED_BLACK_PICTURE("measured_black_picture"),

	/** Playing it here gave no sound. */
	MEASURED_NO_SOUND("measured_no_sound"),

	/** The device is too warm for this now. */
	DEVICE_HOT("device_hot"),

	/** The processor is too busy for this now. */
	DEVICE_BUSY("device_busy"),

	/** Power saving is on. */
	POWER_SAVING("power_saving"),

	/** There is too little free memory now. */
	LOW_MEMORY("low_memory"),

	/** Every decoder is taken now. */
	DECODERS_IN_USE("decoders_in_use"),

	/** The screen connection lacks the copy protection the source needs. */
	SCREEN_HDCP_MISSING("screen_hdcp_missing"),

	/** The viewer turned this off in the settings. */
	TURNED_OFF_BY_USER("turned_off_by_user"),

	/** Another app holds the sound output. */
	OUTPUT_IN_USE("output_in_use"),

	/** The network is too slow for this now. */
	LINE_TOO_SLOW("line_too_slow"),

	/** The system says this plays smoothly. */
	SYSTEM_SAYS_SMOOTH("system_says_smooth"),

	/** The system says this plays, and no more. */
	SYSTEM_SAYS_YES("system_says_yes"),

	/** The system says this plays with dropped pictures. */
	SYSTEM_SAYS_ROUGH("system_says_rough"),

	/** This plays, and the processor does the decoding. */
	NO_DECODER_CHIP("no_decoder_chip"),

	/** It played smoothly here before. */
	MEASURED_SMOOTH("measured_smooth"),

	/** It played here before and dropped pictures. */
	MEASURED_DROPPED_FRAMES("measured_dropped_frames"),

	/** The screen shows the full range of the source. */
	SCREEN_SHOWS_RANGE("screen_shows_range"),

	/** The screen shows the plain layer under the HDR layer. */
	SCREEN_SHOWS_BASE_RANGE("screen_shows_base_range"),

	/** The picture is mapped down to what the screen shows. */
	SCREEN_RANGE_MAPPED("screen_range_mapped"),

	/** The output plays the sound. */
	OUTPUT_PLAYS("output_plays"),

	/** The sound goes to the output untouched. */
	OUTPUT_PASSTHROUGH("output_passthrough"),

	/** Every sample reaches the output unchanged. */
	OUTPUT_BIT_PERFECT("output_bit_perfect"),

	/** The sample rate is changed for the output. */
	OUTPUT_RESAMPLED("output_resampled"),

	/** The channels are mixed down for the output. */
	OUTPUT_DOWNMIXED("output_downmixed"),

	/** The network is fast enough. */
	LINE_FITS("line_fits"),

	/** The system gave no answer. */
	SYSTEM_NO_ANSWER("system_no_answer"),

	/** The system gives answers here that are not to be trusted. */
	SYSTEM_UNRELIABLE("system_unreliable"),

	/** The source does not say the value that was needed. */
	SOURCE_VALUE_MISSING("source_value_missing"),

	/** The network speed is not measured yet. */
	LINE_NOT_MEASURED("line_not_measured"),

	/** No server answered. */
	NETWORK_UNREACHABLE("network_unreachable"),

	/** The server has no such source. */
	SOURCE_MISSING("source_missing"),

	/** The source is damaged. */
	SOURCE_CORRUPT("source_corrupt"),

	/** The source is protected and cannot be unlocked here. */
	SOURCE_PROTECTED("source_protected"),

	/** The server refuses this viewer. */
	ACCESS_DENIED("access_denied"),

	/** The server failed. */
	SERVER_ERROR("server_error"),

	/** The server asks to try later. */
	SERVER_BUSY("server_busy"),

	/** The server cannot make a version that was asked for. */
	SERVER_CANNOT_MAKE("server_cannot_make"),

	/** The list of versions is no longer true. */
	OFFER_STALE("offer_stale"),

	/** The viewer stopped it. */
	STOPPED_BY_USER("stopped_by_user"),

	/** The playing engine failed. */
	ENGINE_FAILED("engine_failed"),

	/** It failed and nothing says why. */
	UNEXPLAINED_ERROR("unexplained_error"),

	/** No version is left to try. */
	NOTHING_LEFT("nothing_left"),
}

internal object ReasonGroups {
	val byName: Map<String, List<ReasonCode>> =
		mapOf(
			"codec" to
				reasons(ReasonCode.VIDEO_CODEC_MISSING, ReasonCode.SOUND_CODEC_MISSING),
			"property" to
				reasons(ReasonCode.CONTAINER_UNSUPPORTED, ReasonCode.OUTPUT_PROPERTY_UNSUPPORTED),
			"combination" to
				reasons(ReasonCode.CONTAINER_CODEC_PAIR_UNSUPPORTED, ReasonCode.MEASURED_NO_SOUND),
			"now" to
				reasons(ReasonCode.DEVICE_HOT, ReasonCode.LINE_TOO_SLOW),
			"accepted" to
				reasons(ReasonCode.SYSTEM_SAYS_SMOOTH, ReasonCode.LINE_FITS),
			"unknown" to
				reasons(ReasonCode.SYSTEM_NO_ANSWER, ReasonCode.LINE_NOT_MEASURED),
			"fault" to
				reasons(ReasonCode.NETWORK_UNREACHABLE, ReasonCode.NOTHING_LEFT),
		)

	private fun reasons(
		first: ReasonCode,
		last: ReasonCode,
	): List<ReasonCode> = ReasonCode.entries.subList(first.ordinal, last.ordinal + 1)
}
