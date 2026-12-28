// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioMixerAttributes
import android.media.AudioTrack
import android.media.Spatializer
import android.os.Build
import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import tv.nomercy.player.core.ports.AudioCapabilitiesSource
import tv.nomercy.player.core.ports.StereoBitstreamDecodingSink

/** One encoded sound a receiver may take, as the player and as the platform call it. */
internal enum class EncodedSound(
	val codec: SoundCodec,
	val mime: String,
	val encoding: Int,
	/** The type of the same sound with objects in it. */
	val objectMime: String? = null,
) {
	AC3(SoundCodec.AC3, MimeTypes.AUDIO_AC3, AudioFormat.ENCODING_AC3),
	EAC3(SoundCodec.EAC3, MimeTypes.AUDIO_E_AC3, AudioFormat.ENCODING_E_AC3, MimeTypes.AUDIO_E_AC3_JOC),
	DTS(SoundCodec.DTS, MimeTypes.AUDIO_DTS, AudioFormat.ENCODING_DTS),
	TRUEHD(SoundCodec.TRUEHD, MimeTypes.AUDIO_TRUEHD, AudioFormat.ENCODING_DOLBY_TRUEHD),
	AC4(SoundCodec.AC4, MimeTypes.AUDIO_AC4, AudioFormat.ENCODING_AC4),
	;

	/** What the sink sends on when the receiver takes it. */
	val untouched: UntouchedTracks =
		UntouchedTracks(
			minChannels = if (mime in StereoBitstreamDecodingSink.ENCODED) SURROUND_CHANNELS else 1,
			versions = if (objectMime == null) emptySet() else setOf("joc", "atmos"),
		)
}

/** One more than stereo. */
private const val SURROUND_CHANNELS = 3

private val OUTPUT_TYPES: Map<Int, SoundOutputType> =
	mapOf(
		AudioDeviceInfo.TYPE_BUILTIN_SPEAKER to SoundOutputType.SPEAKER,
		AudioDeviceInfo.TYPE_HDMI to SoundOutputType.HDMI,
		AudioDeviceInfo.TYPE_HDMI_ARC to SoundOutputType.HDMI,
		AudioDeviceInfo.TYPE_HDMI_EARC to SoundOutputType.HDMI,
		AudioDeviceInfo.TYPE_USB_DEVICE to SoundOutputType.USB,
		AudioDeviceInfo.TYPE_USB_HEADSET to SoundOutputType.USB,
		AudioDeviceInfo.TYPE_BLUETOOTH_A2DP to SoundOutputType.BLUETOOTH,
		AudioDeviceInfo.TYPE_BLE_HEADSET to SoundOutputType.BLUETOOTH,
		AudioDeviceInfo.TYPE_BLE_SPEAKER to SoundOutputType.BLUETOOTH,
	)

/** What the output takes at this moment. Whether it takes encoded sound is the audio sink's own answer. */
@OptIn(UnstableApi::class)
internal class AndroidSoundOutput(
	private val manager: AudioManager,
	private val sink: AudioCapabilitiesSource,
	/** On a TV the sink counts the channels of the receiver; on a phone the device in use tells its own. */
	private val isTv: Boolean,
	/** The viewer has the system play everything as one channel. */
	private val isMono: Boolean = false,
	private val isBluetoothChosen: Boolean = false,
) {
	private val attributes: AudioAttributes =
		AudioAttributes
			.Builder()
			.setUsage(AudioAttributes.USAGE_MEDIA)
			.setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
			.build()

	fun facts(): SoundOutputFacts {
		val device: AudioDeviceInfo? = routedDevice()
		val formats: List<PassthroughFormat> = EncodedSound.entries.mapNotNull(::formatOf)
		val mixerRate: Int? = manager.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull()
		return SoundOutputFacts(
			type = OUTPUT_TYPES[device?.type] ?: SoundOutputType.UNKNOWN,
			passthrough =
				HostAnswer.Known(
					formats,
					Proof.Asked("isPassthroughPlaybackSupported", formats.map { it.codec.id }.namesOr(NONE)),
				),
			maxChannels = answerOf("output channels", channelsOf(device)),
			sampleRatesHz = answerOf("output sample rates", device?.sampleRates?.toSet()?.takeIf { it.isNotEmpty() }),
			bitPerfectRatesHz = answerOf("bit-perfect mixer rates", device?.let(::bitPerfectRates).orEmpty()),
			mixerRateHz = answerOf("PROPERTY_OUTPUT_SAMPLE_RATE", mixerRate),
			spatialChannels = answerOf("canBeSpatialized", spatialChannels()),
		)
	}

	/** The smallest number counts: a TV without a receiver still names the channels a receiver could have. */
	private fun channelsOf(device: AudioDeviceInfo?): Int? =
		listOfNotNull(
			MONO.takeIf { isMono },
			sink.maxChannelCount().takeIf { isTv },
			device?.channelCounts?.maxOrNull(),
		).minOrNull()

	private fun spatialChannels(): Int? {
		if (isMono || Build.VERSION.SDK_INT < Build.VERSION_CODES.S_V2) return null
		val spatializer: Spatializer = manager.spatializer
		val isOn: Boolean = spatializer.isAvailable && spatializer.isEnabled
		return SURROUND_MASKS.entries
			.lastOrNull { (_, mask) -> isOn && spatializer.canBeSpatialized(attributes, decodedFormat(mask)) }
			?.key
	}

	private fun decodedFormat(channelMask: Int): AudioFormat =
		AudioFormat
			.Builder()
			.setEncoding(AudioFormat.ENCODING_PCM_16BIT)
			.setSampleRate(COMMON_RATE_HZ)
			.setChannelMask(channelMask)
			.build()

	private fun routedDevice(): AudioDeviceInfo? =
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
			manager.getAudioDevicesForAttributes(attributes).firstOrNull()
		} else {
			connectedDevice()
		}

	/** Older versions only say whether Bluetooth is chosen. Of several other outputs nobody tells which one plays. */
	private fun connectedDevice(): AudioDeviceInfo? {
		val outputs: List<AudioDeviceInfo> =
			manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).filter { device -> device.type !in CALL_OUTPUTS }
		val (bluetooth: List<AudioDeviceInfo>, others: List<AudioDeviceInfo>) =
			outputs.partition { device -> OUTPUT_TYPES[device.type] == SoundOutputType.BLUETOOTH }
		return (if (isBluetoothChosen) bluetooth else others).singleOrNull()
	}

	private fun formatOf(sound: EncodedSound): PassthroughFormat? {
		val channels: List<Int> = (1..MOST_CHANNELS).filter { count -> isPassedOn(sound.mime, count) }
		if (channels.isEmpty()) return null
		val rates: Set<Int> = untouchedRates(sound.encoding)
		return PassthroughFormat(
			codec = sound.codec,
			maxChannels = answerOf("passthrough channels of ${sound.codec.id}", channels.last()),
			sampleRatesHz = answerOf("passthrough rates of ${sound.codec.id}", rates.takeIf { it.isNotEmpty() }),
			untouched = UntouchedTracks(channels.first(), objectVersionsOf(sound)),
		)
	}

	private fun objectVersionsOf(sound: EncodedSound): Set<String> {
		val isSentOn: Boolean = sound.objectMime?.let { mime -> isPassedOn(mime, channels = 2) } == true
		return if (isSentOn) sound.untouched.versions else emptySet()
	}

	private fun isPassedOn(
		mime: String,
		channels: Int,
	): Boolean {
		val format: Format =
			Format
				.Builder()
				.setSampleMimeType(mime)
				.setChannelCount(channels)
				.setSampleRate(COMMON_RATE_HZ)
				.build()
		return !StereoBitstreamDecodingSink.isStereoBitstream(format) && sink.takesUntouched(format)
	}

	private fun untouchedRates(encoding: Int): Set<Int> =
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
			manager
				.getDirectProfilesForAttributes(attributes)
				.filter { profile -> profile.format == encoding }
				.flatMapTo(sortedSetOf()) { profile -> profile.sampleRates.asList() }
		} else {
			ENCODED_RATES_HZ.filterTo(sortedSetOf()) { rate -> takesRate(encoding, rate) }
		}

	private fun takesRate(
		encoding: Int,
		rate: Int,
	): Boolean {
		val format: AudioFormat =
			AudioFormat
				.Builder()
				.setEncoding(encoding)
				.setSampleRate(rate)
				.setChannelMask(AudioFormat.CHANNEL_OUT_5POINT1)
				.build()
		return AudioTrack.isDirectPlaybackSupported(format, attributes)
	}

	private fun bitPerfectRates(device: AudioDeviceInfo): Set<Int> {
		if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return emptySet()
		return manager
			.getSupportedMixerAttributes(device)
			.filter { mixer -> mixer.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT }
			.mapTo(sortedSetOf()) { mixer -> mixer.format.sampleRate }
	}

	private companion object {
		/** 7.1.2, the largest layout Media3 sends on undecoded. */
		const val MOST_CHANNELS = 10
		const val COMMON_RATE_HZ = 48_000
		const val MONO = 1

		/** Smallest first. */
		val SURROUND_MASKS: Map<Int, Int> =
			mapOf(6 to AudioFormat.CHANNEL_OUT_5POINT1, 8 to AudioFormat.CHANNEL_OUT_7POINT1_SURROUND)

		/** Part of every phone, and never used for a film. */
		val CALL_OUTPUTS: Set<Int> =
			setOf(
				AudioDeviceInfo.TYPE_BUILTIN_EARPIECE,
				AudioDeviceInfo.TYPE_TELEPHONY,
				AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
			)
		val ENCODED_RATES_HZ = listOf(32_000, 44_100, 48_000, 96_000, 192_000)
	}
}
