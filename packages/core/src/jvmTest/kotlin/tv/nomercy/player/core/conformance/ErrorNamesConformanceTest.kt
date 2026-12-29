// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.conformance

import tv.nomercy.player.core.device.Part
import tv.nomercy.player.core.device.ReasonCode
import kotlin.test.Test
import kotlin.test.assertEquals

// contract.json names the types and not their values, so these are the words of web's
// adapters/quality/verdicts.ts: ERROR_PARTS and REASON_CODES, in web's order.
private const val WEB_ERROR_PARTS =
	"container video_decoder screen sound_decoder sound_output line server engine"

private val WEB_REASONS: List<String> =
	"""
	video_codec_missing sound_codec_missing container_unsupported video_profile_unsupported
	video_chroma_unsupported video_bit_depth_unsupported video_hdr_format_unsupported
	video_size_unsupported video_frame_rate_unsupported video_level_unsupported
	video_bitrate_unsupported video_interlaced_unsupported screen_no_hdr
	screen_hdr_format_unsupported sound_version_unsupported sound_channels_unsupported
	sound_sample_rate_unsupported sound_bit_depth_unsupported output_passthrough_unsupported
	output_channels_unsupported output_sample_rate_unsupported video_property_unsupported
	screen_property_unsupported sound_property_unsupported output_property_unsupported
	container_codec_pair_unsupported video_combination_unsupported sound_combination_unsupported
	measured_decode_error measured_black_picture measured_no_sound device_hot device_busy
	power_saving low_memory decoders_in_use screen_hdcp_missing turned_off_by_user output_in_use
	line_too_slow system_says_smooth system_says_yes system_says_rough no_decoder_chip
	measured_smooth measured_dropped_frames screen_shows_range screen_shows_base_range
	screen_range_mapped output_plays output_passthrough output_bit_perfect output_resampled
	output_downmixed line_fits system_no_answer system_unreliable source_value_missing
	line_not_measured network_unreachable source_missing source_corrupt source_protected
	access_denied server_error server_busy server_cannot_make offer_stale stopped_by_user
	engine_failed unexplained_error nothing_left
	""".trim().split(Regex("\\s+"))

class ErrorNamesConformanceTest {
	@Test
	fun thePartOfAnErrorCarriesWebsWords() {
		assertEquals(WEB_ERROR_PARTS.split(" "), Part.entries.map { it.id })
	}

	@Test
	fun theReasonsCarryWebsWords() {
		assertEquals(WEB_REASONS.toSet(), ReasonCode.entries.map { it.id }.toSet())
		assertEquals(WEB_REASONS.size, ReasonCode.entries.size)
	}
}
