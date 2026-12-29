// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

/** All reasons, by the kind of verdict that may carry them. */
public val REASON_CODES: Map<String, List<ReasonCode>> = ReasonGroups.byName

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
