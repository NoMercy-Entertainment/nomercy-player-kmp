// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import kotlinx.coroutines.flow.Flow

/** What a platform said. No answer stays "not known": the judges never read it as a yes or a no. */
public sealed interface HostAnswer<out Value> {
	public data class Known<out Value>(
		val value: Value,
		val proof: Proof,
	) : HostAnswer<Value>

	public data class NotKnown(
		val reason: ReasonCode,
		val proof: Proof = Proof.NotKnown,
	) : HostAnswer<Nothing>
}

/** How one decoder keeps up with one size at one frame rate, asked together. */
public enum class DecoderPace { SMOOTH, MAY_STUTTER, TOO_MUCH }

/** The size and speed of one decoder. */
public interface PictureLimits {
	/** The longest side for a picture of this shape, in pixels. */
	public fun longestSide(isPortrait: Boolean): HostAnswer<Int>

	public fun frameRate(): HostAnswer<Double>

	public fun pace(
		width: Int,
		height: Int,
		frameRate: Double,
	): HostAnswer<DecoderPace>
}

public data class VideoDecoderFacts(
	val name: String,
	val isChip: HostAnswer<Boolean>,
	/** Lowercase names without spaces: high10, main. */
	val profiles: HostAnswer<Set<String>>,
	/** A set, because a second engine may get only the 10-bit files. */
	val bitDepths: HostAnswer<Set<Int>>,
	val chroma: HostAnswer<Set<Chroma>>,
	/** The Dolby Vision profiles it opens, a compatible base picture included. */
	val hdrVersions: HostAnswer<Set<String>>,
	val maxLevel: HostAnswer<Double>,
	/** In bits per second. */
	val maxBitrate: HostAnswer<Int>,
	val playsInterlaced: HostAnswer<Boolean>,
	val limits: PictureLimits,
	/** Whether it can hand its picture straight to the screen. An answer only: no verdict reads it. */
	val tunnels: HostAnswer<Boolean> = HostAnswer.NotKnown(ReasonCode.SYSTEM_NO_ANSWER),
	/** A software decoder has no limit of its own on profile, bit depth, color, size or speed. */
	val takesEveryForm: Boolean = false,
	/** Whether the device has a chip for this codec, also when the player does not use it. */
	val hasChipOnBoard: HostAnswer<Boolean> = HostAnswer.NotKnown(ReasonCode.SYSTEM_NO_ANSWER),
)

public interface VideoDecoderHost {
	/** Every decoder for this codec, best first. A known empty list means the codec cannot play. */
	public fun decoders(codec: VideoCodec): HostAnswer<List<VideoDecoderFacts>>
}

public data class ScreenFacts(
	/** The HDR ranges the screen shows. Empty on a normal screen. */
	val ranges: HostAnswer<Set<VideoRange>>,
	/** Whether the engine turns HDR into normal color for this screen. */
	val mapsRange: HostAnswer<Boolean>,
)

public data class SoundDecoderFacts(
	val name: String,
	val versions: HostAnswer<Set<String>>,
	val maxChannels: HostAnswer<Int>,
	val sampleRatesHz: HostAnswer<List<IntRange>>,
	val maxBitDepth: HostAnswer<Int>,
	/** A software decoder takes every version, channel count, rate and depth of its codec. */
	val takesEveryForm: Boolean = false,
)

public interface SoundDecoderHost {
	public fun decoders(codec: SoundCodec): HostAnswer<List<SoundDecoderFacts>>
}

/** Which tracks of an encoded format the player sends on untouched. It decodes the others itself. */
public data class UntouchedTracks(
	val minChannels: Int = 1,
	/** Versions that are sent on with any number of channels. */
	val versions: Set<String> = emptySet(),
) {
	internal fun passesOn(track: SoundFacts): Boolean {
		val channels: Int = track.channels ?: return true
		return channels >= minChannels || track.version in versions
	}
}

/** One encoded format the output takes untouched. */
public data class PassthroughFormat(
	val codec: SoundCodec,
	val maxChannels: HostAnswer<Int>,
	val sampleRatesHz: HostAnswer<Set<Int>>,
	val untouched: UntouchedTracks = UntouchedTracks(),
)

/** SPEAKER is the device's own sound: its speaker or what hangs on its jack. */
public enum class SoundOutputType { SPEAKER, HDMI, USB, BLUETOOTH, UNKNOWN }

public data class SoundOutputFacts(
	val type: SoundOutputType,
	val passthrough: HostAnswer<List<PassthroughFormat>>,
	val maxChannels: HostAnswer<Int>,
	val sampleRatesHz: HostAnswer<Set<Int>>,
	val bitPerfectRatesHz: HostAnswer<Set<Int>>,
	/** The rate everything is mixed at when playback is not bit-perfect. */
	val mixerRateHz: HostAnswer<Int>,
	/** The most channels the system turns into spatial sound here, on headphones for example. */
	val spatialChannels: HostAnswer<Int> = HostAnswer.NotKnown(ReasonCode.SYSTEM_NO_ANSWER),
	/** The channels the sound is mixed to now; the output may be able to take more. */
	val mixChannels: HostAnswer<Int> = HostAnswer.NotKnown(ReasonCode.SYSTEM_NO_ANSWER),
)

/** Tells one screen or receiver from another one. Null: nobody names it, so another one goes unnoticed. */
public data class OutputNames(
	val screen: String? = null,
	val sound: String? = null,
)

/** The device has it hard now. A large picture is then tried last; it is never taken away. */
public enum class DeviceStrain(
	public val reason: ReasonCode,
	public val property: String,
) {
	HEAT(ReasonCode.DEVICE_HOT, PropertyName.HEAT),
	LOAD(ReasonCode.DEVICE_BUSY, PropertyName.LOAD),
	POWER(ReasonCode.POWER_SAVING, PropertyName.POWER),
	MEMORY(ReasonCode.LOW_MEMORY, PropertyName.MEMORY),
}

/** Something that holds a part back now and may be gone in a minute. */
public data class Restriction(
	val part: Part,
	val reason: ReasonCode,
	val property: String,
	val source: FactValue,
	val device: FactValue,
	/** Null: it holds for every codec. */
	val videoCodec: VideoCodec? = null,
	val soundCodec: SoundCodec? = null,
	/** For the surround setting: turning it on changes nothing for the other tracks. */
	val untouched: UntouchedTracks = UntouchedTracks(),
)

/** What the player opens, and what it reads out of it. */
public interface ContainerHost {
	public fun containers(): HostAnswer<List<SourceContainer>>

	/** Whether the player reads this video or sound codec out of this container. */
	public fun reads(
		container: SourceContainer,
		video: VideoCodec?,
		sound: SoundCodec?,
	): HostAnswer<Boolean>
}

/** Says when to ask the device again. */
public interface DeviceChanges {
	/** Emits when an answer may be different: another output or screen, heat, power saving, a call. */
	public fun changes(): Flow<Unit>
}

/** Everything one platform says about the device. Each platform fills it; the judges read only this. */
public interface DeviceHost :
	ContainerHost,
	DeviceChanges {
	/** Names the device, its system and their versions: what was measured holds for this name only. */
	public val name: String

	/** True on a phone, tablet or TV: playing without a decoder chip counts as rough there. */
	public val needsDecoderChip: Boolean
	public val videoDecoders: VideoDecoderHost
	public val soundDecoders: SoundDecoderHost

	public fun screen(): ScreenFacts

	public fun soundOutput(): SoundOutputFacts

	/** What picture and sound go to now: a failure that was measured counts for these only. */
	public fun outputNames(): OutputNames = OutputNames()

	public fun strains(): Set<DeviceStrain>

	public fun restrictions(): List<Restriction>
}
