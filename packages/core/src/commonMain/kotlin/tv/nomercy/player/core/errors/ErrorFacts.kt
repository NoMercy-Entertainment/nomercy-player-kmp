// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.errors

import tv.nomercy.player.core.device.Part
import tv.nomercy.player.core.device.ReasonCode
import tv.nomercy.player.core.events.PlayerErrorEvent

/** The key under which an error carries its [ErrorFacts] in its context. */
public const val ERROR_FACTS: String = "facts"

/** What the engine knew about the track it failed on. A value it did not have is null. */
public data class FailedSource(
	val id: String? = null,
	val mimeType: String? = null,
	val codecs: String? = null,
	val width: Int? = null,
	val height: Int? = null,
	val frameRate: Double? = null,
	val bitrate: Int? = null,
	val sampleRateHz: Int? = null,
	val channels: Int? = null,
	/** The transfer function of the picture: `pq`, `hlg` or `sdr`. */
	val colorTransfer: String? = null,
) {
	override fun toString(): String =
		listOfNotNull(
			id,
			mimeType,
			codecs,
			width?.let { "${width}x$height" },
			frameRate?.let { "$it fps" },
			bitrate?.let { "$it bit/s" },
			sampleRateHz?.let { "$it Hz" },
			channels?.let { "$it channels" },
			colorTransfer,
		).joinToString(" ")
}

/** The platform's own words. */
public data class PlatformAnswer(
	/** The name or number the platform gives this failure. */
	val code: String,
	val text: String? = null,
	val decoder: String? = null,
	/** True for a decoder chip, false for a decoder that runs on the processor, null when not known. */
	val isHardwareDecoder: Boolean? = null,
	val httpStatus: Int? = null,
)

/** The device playback broke on. Holds no name a person gave to a device. */
public data class FailedDevice(
	/** Model, system and their versions. */
	val name: String,
	val screenRanges: List<String> = emptyList(),
	val soundOutput: String? = null,
)

/** Everything a developer needs to solve one failure. */
public data class ErrorFacts(
	/** Where playback broke. Null when the reason does not say. */
	val part: Part?,
	val platform: PlatformAnswer? = null,
	val source: FailedSource? = null,
	val device: FailedDevice? = null,
	/** The place in the film, in seconds. */
	val atSeconds: Double? = null,
	/** What the player tried before it gave up, in order. */
	val tried: List<String> = emptyList(),
	/** The process of the app that failed, named only when it is not the main one. */
	val processName: String? = null,
) {
	override fun toString(): String =
		listOfNotNull(
			part?.let { "part=${it.id}" },
			platform?.let { "platform=$it" },
			source?.let { "source=$it" },
			device?.let { "device=$it" },
			atSeconds?.let { "atSeconds=$it" },
			tried.takeIf { it.isNotEmpty() }?.let { "tried=$it" },
			processName?.let { "processName=$it" },
		).joinToString(prefix = "ErrorFacts(", postfix = ")")
}

/** What an error that reached a listener carries. Null when the failing layer knew no more than its message. */
public val PlayerErrorEvent.facts: ErrorFacts?
	get() = context[ERROR_FACTS] as? ErrorFacts

/** The same for a thrown error. */
public val PlayerError.facts: ErrorFacts?
	get() = context[ERROR_FACTS] as? ErrorFacts

/** Where an error broke: what the engine named, else what its reason says. Null when neither does. */
public val PlayerErrorEvent.part: Part?
	get() = facts?.part ?: reason?.let(::partOfReason)

/** The same for a thrown error. */
public val PlayerError.part: Part?
	get() = facts?.part

private val NAMED_BY_REASON: Map<ReasonCode, Part> =
	mapOf(
		ReasonCode.NETWORK_UNREACHABLE to Part.LINE,
		ReasonCode.LINE_TOO_SLOW to Part.LINE,
		ReasonCode.SOURCE_MISSING to Part.SERVER,
		ReasonCode.ACCESS_DENIED to Part.SERVER,
		ReasonCode.SERVER_ERROR to Part.SERVER,
		ReasonCode.SERVER_BUSY to Part.SERVER,
		ReasonCode.SOURCE_CORRUPT to Part.CONTAINER,
		ReasonCode.SOURCE_PROTECTED to Part.CONTAINER,
		ReasonCode.ENGINE_FAILED to Part.ENGINE,
	)

/** The part a reason names on its own, the same list as web's. */
public fun partOfReason(reason: ReasonCode): Part? = NAMED_BY_REASON[reason]

private val PARTS: Map<ReasonCode, Part> =
	mapOf(
		ReasonCode.CONTAINER_UNSUPPORTED to Part.CONTAINER,
		ReasonCode.CONTAINER_CODEC_PAIR_UNSUPPORTED to Part.CONTAINER,
		ReasonCode.DECODERS_IN_USE to Part.VIDEO_DECODER,
		ReasonCode.NO_DECODER_CHIP to Part.VIDEO_DECODER,
		ReasonCode.MEASURED_DECODE_ERROR to Part.VIDEO_DECODER,
		ReasonCode.MEASURED_BLACK_PICTURE to Part.VIDEO_DECODER,
		ReasonCode.MEASURED_DROPPED_FRAMES to Part.VIDEO_DECODER,
		ReasonCode.MEASURED_NO_SOUND to Part.SOUND_OUTPUT,
		ReasonCode.OUTPUT_IN_USE to Part.SOUND_OUTPUT,
		ReasonCode.SERVER_CANNOT_MAKE to Part.SERVER,
		ReasonCode.OFFER_STALE to Part.SERVER,
	) + NAMED_BY_REASON

private val PART_PREFIXES: Map<String, Part> =
	mapOf(
		"VIDEO_" to Part.VIDEO_DECODER,
		"SCREEN_" to Part.SCREEN,
		"SOUND_" to Part.SOUND_DECODER,
		"OUTPUT_" to Part.SOUND_OUTPUT,
	)

/** The part a reason is about. [isAboutSound] tells a failed sound decoder from a failed picture decoder. */
internal fun partOf(
	reason: ReasonCode,
	isAboutSound: Boolean = false,
): Part? {
	val part: Part? =
		PARTS[reason] ?: PART_PREFIXES.entries.firstOrNull { reason.name.startsWith(it.key) }?.value
	return if (isAboutSound && part == Part.VIDEO_DECODER) Part.SOUND_DECODER else part
}
