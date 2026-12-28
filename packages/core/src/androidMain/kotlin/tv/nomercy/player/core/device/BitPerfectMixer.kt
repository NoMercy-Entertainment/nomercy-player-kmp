// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import android.annotation.TargetApi
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioMixerAttributes
import android.os.Build

/** Every way in which this output takes sound without mixing. */
@TargetApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
internal fun AudioManager.bitPerfectWays(device: AudioDeviceInfo): List<AudioMixerAttributes> =
	getSupportedMixerAttributes(device)
		.filter { way -> way.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT }

/** Null for encoded sound. */
internal fun AudioFormat.toPcmFormat(): PcmFormat? = pcmFormatOf(encoding, sampleRate, channelCount)

/** Media3 numbers the encodings as the platform does. */
internal fun pcmFormatOf(
	encoding: Int,
	sampleRate: Int,
	channels: Int,
): PcmFormat? =
	PCM_DEPTHS[encoding]?.let { depth ->
		PcmFormat(depth, sampleRate, channels, isFloat = encoding == AudioFormat.ENCODING_PCM_FLOAT)
	}

/** Null when the encoding tells no depth, as for every lossy file. */
internal fun bitDepthOf(encoding: Int): Int? = PCM_DEPTHS[encoding]

private val PCM_DEPTHS: Map<Int, Int> =
	mapOf(
		AudioFormat.ENCODING_PCM_16BIT to 16,
		AudioFormat.ENCODING_PCM_24BIT_PACKED to 24,
		AudioFormat.ENCODING_PCM_32BIT to 32,
		AudioFormat.ENCODING_PCM_FLOAT to 32,
	)

/** Asks the system to send the sound of this app to one output without mixing, and gives that back. */
@TargetApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
internal class BitPerfectMixer(
	private val manager: AudioManager,
	/** The same as those of the track: the system finds the request by them. */
	private val attributes: AudioAttributes,
	private val onFailure: (RuntimeException) -> Unit,
) {
	private data class Asked(
		val device: AudioDeviceInfo,
		val format: AudioFormat,
	)

	private var held: AudioDeviceInfo? = null

	/** Also set when the system said no, so that every event does not ask again. */
	private var asked: Asked? = null
	private var isAskedAgain: Boolean = false

	fun isHeldElsewhere(device: AudioDeviceInfo?): Boolean = held != null && held != device

	/** Asks for a new format or device, and once more when the system took back what it gave. */
	fun keep(
		device: AudioDeviceInfo,
		format: AudioFormat,
	) {
		val wanted = Asked(device, format)
		val isRepeated: Boolean = wanted == asked
		val isSettled: Boolean = isAskedAgain || granted(device) != null
		if (isRepeated && isSettled) return
		request(device, format)
		asked = wanted
		isAskedAgain = isRepeated
	}

	fun askAgain() {
		isAskedAgain = false
	}

	fun route(device: AudioDeviceInfo?): BitPerfectRoute =
		BitPerfectRoute(
			type = OUTPUT_TYPES[device?.type] ?: SoundOutputType.UNKNOWN,
			taken = device?.let(manager::bitPerfectWays).orEmpty().mapNotNullTo(mutableSetOf()) { it.format.toPcmFormat() },
			granted = device?.let(::granted),
		)

	private fun granted(device: AudioDeviceInfo): PcmFormat? =
		manager
			.getPreferredMixerAttributes(attributes, device)
			?.takeIf { way -> way.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT }
			?.format
			?.toPcmFormat()

	/** Whether the system took the request for a track with exactly this format. */
	fun request(
		device: AudioDeviceInfo,
		format: AudioFormat,
	): Boolean {
		giveBack()
		val way: AudioMixerAttributes = manager.bitPerfectWays(device).firstOrNull { it.takes(format) } ?: return false
		val isTaken: Boolean = reporting { manager.setPreferredMixerAttributes(attributes, device, way) }
		if (isTaken) held = device
		return isTaken
	}

	// Another format than the one of the track makes the system mix again, without a word.
	private fun AudioMixerAttributes.takes(track: AudioFormat): Boolean =
		format.toPcmFormat()?.isCovered == true &&
			format.encoding == track.encoding &&
			format.sampleRate == track.sampleRate &&
			format.channelMask == track.channelMask

	/** Leaves nothing behind for the next sound of this app. Safe to call twice. */
	fun giveBack() {
		asked = null
		val device: AudioDeviceInfo = held ?: return
		held = null
		reporting { manager.clearPreferredMixerAttributes(attributes, device) }
	}

	private fun reporting(call: () -> Boolean): Boolean =
		try {
			call()
		} catch (refused: SecurityException) {
			onFailure(refused)
			false
		} catch (refused: IllegalArgumentException) {
			onFailure(refused)
			false
		}
}
