// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

/** Why a part of a version plays or not. A closed list, shared with the server and the web player. */
public enum class ReasonCode(
	public val id: String,
) {
	VIDEO_CODEC_MISSING("video_codec_missing"),
	SOUND_CODEC_MISSING("sound_codec_missing"),

	CONTAINER_UNSUPPORTED("container_unsupported"),
	VIDEO_PROFILE_UNSUPPORTED("video_profile_unsupported"),
	VIDEO_CHROMA_UNSUPPORTED("video_chroma_unsupported"),
	VIDEO_BIT_DEPTH_UNSUPPORTED("video_bit_depth_unsupported"),
	VIDEO_HDR_FORMAT_UNSUPPORTED("video_hdr_format_unsupported"),
	VIDEO_SIZE_UNSUPPORTED("video_size_unsupported"),
	VIDEO_FRAME_RATE_UNSUPPORTED("video_frame_rate_unsupported"),
	VIDEO_LEVEL_UNSUPPORTED("video_level_unsupported"),
	VIDEO_BITRATE_UNSUPPORTED("video_bitrate_unsupported"),
	VIDEO_INTERLACED_UNSUPPORTED("video_interlaced_unsupported"),
	SCREEN_NO_HDR("screen_no_hdr"),
	SCREEN_HDR_FORMAT_UNSUPPORTED("screen_hdr_format_unsupported"),
	SOUND_VERSION_UNSUPPORTED("sound_version_unsupported"),
	SOUND_CHANNELS_UNSUPPORTED("sound_channels_unsupported"),
	SOUND_SAMPLE_RATE_UNSUPPORTED("sound_sample_rate_unsupported"),
	SOUND_BIT_DEPTH_UNSUPPORTED("sound_bit_depth_unsupported"),
	OUTPUT_PASSTHROUGH_UNSUPPORTED("output_passthrough_unsupported"),
	OUTPUT_CHANNELS_UNSUPPORTED("output_channels_unsupported"),
	OUTPUT_SAMPLE_RATE_UNSUPPORTED("output_sample_rate_unsupported"),
	VIDEO_PROPERTY_UNSUPPORTED("video_property_unsupported"),
	SCREEN_PROPERTY_UNSUPPORTED("screen_property_unsupported"),
	SOUND_PROPERTY_UNSUPPORTED("sound_property_unsupported"),
	OUTPUT_PROPERTY_UNSUPPORTED("output_property_unsupported"),

	CONTAINER_CODEC_PAIR_UNSUPPORTED("container_codec_pair_unsupported"),
	VIDEO_COMBINATION_UNSUPPORTED("video_combination_unsupported"),
	SOUND_COMBINATION_UNSUPPORTED("sound_combination_unsupported"),
	MEASURED_DECODE_ERROR("measured_decode_error"),
	MEASURED_BLACK_PICTURE("measured_black_picture"),
	MEASURED_NO_SOUND("measured_no_sound"),

	DEVICE_HOT("device_hot"),
	DEVICE_BUSY("device_busy"),
	POWER_SAVING("power_saving"),
	LOW_MEMORY("low_memory"),
	DECODERS_IN_USE("decoders_in_use"),
	SCREEN_HDCP_MISSING("screen_hdcp_missing"),
	TURNED_OFF_BY_USER("turned_off_by_user"),
	OUTPUT_IN_USE("output_in_use"),
	LINE_TOO_SLOW("line_too_slow"),

	SYSTEM_SAYS_SMOOTH("system_says_smooth"),
	SYSTEM_SAYS_YES("system_says_yes"),
	SYSTEM_SAYS_ROUGH("system_says_rough"),
	NO_DECODER_CHIP("no_decoder_chip"),
	MEASURED_SMOOTH("measured_smooth"),
	MEASURED_DROPPED_FRAMES("measured_dropped_frames"),
	SCREEN_SHOWS_RANGE("screen_shows_range"),
	SCREEN_SHOWS_BASE_RANGE("screen_shows_base_range"),
	SCREEN_RANGE_MAPPED("screen_range_mapped"),
	OUTPUT_PLAYS("output_plays"),
	OUTPUT_PASSTHROUGH("output_passthrough"),
	OUTPUT_BIT_PERFECT("output_bit_perfect"),
	OUTPUT_RESAMPLED("output_resampled"),
	OUTPUT_DOWNMIXED("output_downmixed"),
	LINE_FITS("line_fits"),

	SYSTEM_NO_ANSWER("system_no_answer"),
	SYSTEM_UNRELIABLE("system_unreliable"),
	SOURCE_VALUE_MISSING("source_value_missing"),
	LINE_NOT_MEASURED("line_not_measured"),

	NETWORK_UNREACHABLE("network_unreachable"),
	SOURCE_MISSING("source_missing"),
	SOURCE_CORRUPT("source_corrupt"),
	SOURCE_PROTECTED("source_protected"),
	ACCESS_DENIED("access_denied"),
	SERVER_ERROR("server_error"),
	SERVER_BUSY("server_busy"),
	SERVER_CANNOT_MAKE("server_cannot_make"),
	OFFER_STALE("offer_stale"),
	STOPPED_BY_USER("stopped_by_user"),
	ENGINE_FAILED("engine_failed"),
	UNEXPLAINED_ERROR("unexplained_error"),
	NOTHING_LEFT("nothing_left"),
}

private fun between(
	first: ReasonCode,
	last: ReasonCode,
): List<ReasonCode> = ReasonCode.entries.subList(first.ordinal, last.ordinal + 1)

/** All reasons, by the kind of verdict that may carry them. */
public val REASON_CODES: Map<String, List<ReasonCode>> =
	mapOf(
		"codec" to between(ReasonCode.VIDEO_CODEC_MISSING, ReasonCode.SOUND_CODEC_MISSING),
		"property" to between(ReasonCode.CONTAINER_UNSUPPORTED, ReasonCode.OUTPUT_PROPERTY_UNSUPPORTED),
		"combination" to between(ReasonCode.CONTAINER_CODEC_PAIR_UNSUPPORTED, ReasonCode.MEASURED_NO_SOUND),
		"now" to between(ReasonCode.DEVICE_HOT, ReasonCode.LINE_TOO_SLOW),
		"accepted" to between(ReasonCode.SYSTEM_SAYS_SMOOTH, ReasonCode.LINE_FITS),
		"unknown" to between(ReasonCode.SYSTEM_NO_ANSWER, ReasonCode.LINE_NOT_MEASURED),
		"fault" to between(ReasonCode.NETWORK_UNREACHABLE, ReasonCode.NOTHING_LEFT),
	)

/** The translation key of the text for a viewer. */
public fun reasonTextKey(reason: ReasonCode): String = "core.reason.${reason.id}"

private val NO_ACCESS: Set<Int> = setOf(401, 403)
private val GONE: Set<Int> = setOf(404, 410)
private const val FIRST_SERVER_FAULT = 500
private const val TOO_MANY_REQUESTS = 429

/** What an HTTP status says went wrong; 0 when no server answered. */
public fun reasonOfStatus(status: Int): ReasonCode =
	when {
		status == 0 -> ReasonCode.NETWORK_UNREACHABLE
		status in NO_ACCESS -> ReasonCode.ACCESS_DENIED
		status in GONE -> ReasonCode.SOURCE_MISSING
		status == TOO_MANY_REQUESTS -> ReasonCode.SERVER_BUSY
		status >= FIRST_SERVER_FAULT -> ReasonCode.SERVER_ERROR
		else -> ReasonCode.UNEXPLAINED_ERROR
	}

/** The registered property names. The list is open: a reader keeps a name it does not know. */
public object PropertyName {
	public const val CONTAINER: String = "container"
	public const val PROFILE: String = "profile"
	public const val LEVEL: String = "level"
	public const val BIT_DEPTH: String = "bit_depth"
	public const val CHROMA: String = "chroma"

	/** The longest side, in pixels. */
	public const val SIZE: String = "size"
	public const val FRAME_RATE: String = "frame_rate"

	/** In kbit/s. */
	public const val BITRATE: String = "bitrate"
	public const val INTERLACED: String = "interlaced"
	public const val RANGE: String = "range"
	public const val HDR_VERSION: String = "hdr_version"
	public const val VERSION: String = "version"
	public const val CHANNELS: String = "channels"

	/** In Hz. */
	public const val SAMPLE_RATE: String = "sample_rate"
	public const val SOUND_BIT_DEPTH: String = "sound_bit_depth"
	public const val PASSTHROUGH: String = "passthrough"
	public const val FREE_DECODERS: String = "free_decoders"
	public const val HDCP: String = "hdcp"
	public const val HEAT: String = "heat"

	/** Of the processor. */
	public const val LOAD: String = "load"
	public const val POWER: String = "power"
	public const val MEMORY: String = "memory"
	public const val SURROUND_SETTING: String = "surround_setting"
	public const val HDR_SETTING: String = "hdr_setting"
	public const val OUTPUT_OWNER: String = "output_owner"
}
