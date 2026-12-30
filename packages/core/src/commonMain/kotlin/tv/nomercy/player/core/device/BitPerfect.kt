// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

/** Whether the sound reaches the output unchanged, or the first thing that keeps it from that. */
public enum class BitPerfectReason {
	ACTIVE,
	TURNED_OFF,

	/** This platform, or this version of it, always mixes. */
	PLATFORM_CANNOT,
	NOTHING_PLAYS,
	OUTPUT_NOT_KNOWN,

	/** Only a USB output can take sound that is not mixed. */
	OUTPUT_NOT_USB,

	/** Only 16-bit and 24-bit whole numbers in mono or stereo count as unchanged. */
	FORMAT_NOT_COVERED,

	/** The output gets another depth, rate or number of channels than the file has. */
	FORMAT_CHANGED,

	/** The output has no way to take this format without mixing. */
	FORMAT_NOT_TAKEN,
	CROSSFADE,
	SOFTWARE_GAIN,
	EFFECTS,
	SPEED,
	OFFLOAD,
	OTHER_SOUND,

	/** The player fades the first moment in, at the start and after a seek. This passes by itself. */
	FADE_IN,

	/** The system did not give the output to this player, or took it back. */
	NOT_GRANTED,
}

/** What the viewer asked for and what really happens. The two are shown apart: a wish is no proof. */
public data class BitPerfectState(
	val isWished: Boolean,
	val reason: BitPerfectReason,
) {
	val isActive: Boolean get() = reason == BitPerfectReason.ACTIVE
}

internal const val HIGH_RESOLUTION_DEPTH = 24

/** Sound that is not encoded, as a decoder gives it and an output takes it. */
internal data class PcmFormat(
	val bitDepth: Int,
	val sampleRateHz: Int,
	val channels: Int,
	val isFloat: Boolean = false,
) {
	val isCovered: Boolean get() = !isFloat && bitDepth in COVERED_DEPTHS && channels in COVERED_CHANNELS

	/** Whether a file of this kind goes out unchanged in this format. A null rate: the rate is not known. */
	fun holds(
		channels: Int,
		sampleRateHz: Int?,
	): Boolean = isCovered && this.channels == channels && (sampleRateHz == null || this.sampleRateHz == sampleRateHz)

	/** A float holds every 24-bit sample exactly, so floats from such a file still are its own samples. */
	fun ofFile(fileBitDepth: Int?): PcmFormat =
		if (isFloat && fileBitDepth == HIGH_RESOLUTION_DEPTH) copy(bitDepth = fileBitDepth, isFloat = false) else this

	private companion object {
		val COVERED_DEPTHS = setOf(16, 24)
		val COVERED_CHANNELS = 1..2
	}
}

/** The sound that plays now. Null formats: it is not decoded here. */
internal data class PlayedSound(
	val decoded: PcmFormat?,
	val delivered: PcmFormat?,
	/** Null when the file does not tell, or when it has no depth of its own. */
	val fileBitDepth: Int? = null,
	/** What changes it on the way, or may do so. */
	val changes: Set<BitPerfectReason> = emptySet(),
)

/** What the output of this sound says about playing without mixing. */
internal data class BitPerfectRoute(
	val type: SoundOutputType,
	val taken: Set<PcmFormat>,
	/** Read back from the system. Null: this player holds nothing. */
	val granted: PcmFormat?,
)

/** Active only when every condition is proven. A null [route] is a platform that always mixes. */
internal fun bitPerfectReason(
	isWished: Boolean,
	route: BitPerfectRoute?,
	sound: PlayedSound?,
): BitPerfectReason =
	when {
		!isWished -> BitPerfectReason.TURNED_OFF
		route == null -> BitPerfectReason.PLATFORM_CANNOT
		sound == null -> BitPerfectReason.NOTHING_PLAYS
		else ->
			route.outputBlock()
				?: sound.formatBlock()
				?: BitPerfectReason.FORMAT_NOT_TAKEN.takeIf { sound.delivered !in route.taken }
				?: sound.changes.minOrNull()
				?: BitPerfectReason.NOT_GRANTED.takeIf { sound.delivered != route.granted }
				?: BitPerfectReason.ACTIVE
	}

private fun BitPerfectRoute.outputBlock(): BitPerfectReason? =
	when (type) {
		SoundOutputType.USB -> null
		SoundOutputType.UNKNOWN -> BitPerfectReason.OUTPUT_NOT_KNOWN
		SoundOutputType.SPEAKER, SoundOutputType.HDMI, SoundOutputType.BLUETOOTH,
		SoundOutputType.HEADPHONES, SoundOutputType.CAST,
		-> BitPerfectReason.OUTPUT_NOT_USB
	}

private fun PlayedSound.formatBlock(): BitPerfectReason? {
	val isWhole: Boolean = fileBitDepth == null || fileBitDepth == decoded?.bitDepth
	return when {
		decoded?.isCovered != true -> BitPerfectReason.FORMAT_NOT_COVERED
		!isWhole || delivered != decoded -> BitPerfectReason.FORMAT_CHANGED
		else -> null
	}
}
