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
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.AudioDeviceInfoBuilder
import org.robolectric.shadows.ShadowAudioManager
import java.util.concurrent.Executor

/** Mixes at 48 kHz and has a surround setting; the stock shadow tells neither. */
@Implements(AudioManager::class)
class MixingAudio : ShadowAudioManager() {
	var surroundMode: Int = AudioManager.ENCODED_SURROUND_OUTPUT_AUTO

	@Implementation
	fun getProperty(key: String): String? = "48000".takeIf { key == AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE }

	@Implementation(minSdk = 32)
	fun getEncodedSurroundMode(): Int = surroundMode
}

/** The stock builder leaves the name and both lists out, which no real output does. */
@Implements(AudioDeviceInfo::class)
class StereoOutput {
	private var shownName: CharSequence = "Television"

	@Implementation
	fun getProductName(): CharSequence = shownName

	@Implementation
	fun getChannelCounts(): IntArray = intArrayOf(2)

	@Implementation
	fun getSampleRates(): IntArray = intArrayOf(48_000, 96_000)
}

/** Media goes to a USB converter that plays 96 kHz without mixing. */
@Implements(AudioManager::class, minSdk = 34)
class UsbConverterAudio : ShadowAudioManager() {
	var output: AudioDeviceInfo = AudioDeviceInfoBuilder.newBuilder().setType(AudioDeviceInfo.TYPE_USB_DEVICE).build()

	@Implementation
	override fun getAudioDevicesForAttributes(attributes: AudioAttributes): List<AudioDeviceInfo> = listOf(output)

	/** Also offers 192 kHz as floats, which the player never sends. */
	var hasFloatWay: Boolean = false

	@Implementation
	fun getSupportedMixerAttributes(device: AudioDeviceInfo): List<AudioMixerAttributes> {
		if (device.type != AudioDeviceInfo.TYPE_USB_DEVICE) return emptyList()
		val packed: AudioMixerAttributes = untouched(AudioFormat.ENCODING_PCM_24BIT_PACKED, 96_000)
		val floats: AudioMixerAttributes = untouched(AudioFormat.ENCODING_PCM_FLOAT, 192_000)
		return listOfNotNull(packed, floats.takeIf { hasFloatWay })
	}

	private fun untouched(
		encoding: Int,
		rateHz: Int,
	): AudioMixerAttributes {
		val format: AudioFormat =
			AudioFormat
				.Builder()
				.setEncoding(encoding)
				.setSampleRate(rateHz)
				.setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
				.build()
		val behavior: Int = AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT
		return AudioMixerAttributes.Builder(format).setMixerBehavior(behavior).build()
	}

	/** The attributes of the last request that was made. */
	var askedWith: AudioAttributes? = null
	var requests: Int = 0
	var givenBack: Int = 0
	var isRefusing: Boolean = false
	var failure: RuntimeException? = null
	private var granted: AudioMixerAttributes? = null

	/** Another app asked for the output. */
	fun takeBack() {
		granted = null
	}

	val mixerListeners: MutableList<AudioManager.OnPreferredMixerAttributesChangedListener> = mutableListOf()

	@Implementation
	fun addOnPreferredMixerAttributesChangedListener(
		executor: Executor,
		listener: AudioManager.OnPreferredMixerAttributesChangedListener,
	) {
		mixerExecutors += executor
		mixerListeners += listener
	}

	val mixerExecutors: MutableList<Executor> = mutableListOf()

	@Implementation
	fun removeOnPreferredMixerAttributesChangedListener(
		listener: AudioManager.OnPreferredMixerAttributesChangedListener,
	) {
		mixerListeners -= listener
	}

	/** The system says that the request no longer holds. */
	fun tellMixerChanged() {
		val attributes: AudioAttributes = checkNotNull(askedWith)
		mixerListeners.toList().forEach { it.onPreferredMixerAttributesChanged(attributes, output, null) }
	}

	@Implementation
	fun setPreferredMixerAttributes(
		attributes: AudioAttributes,
		device: AudioDeviceInfo,
		mixerAttributes: AudioMixerAttributes,
	): Boolean {
		askedWith = attributes
		askedFor = device
		requests++
		failure?.let { throw it }
		if (!isRefusing) granted = mixerAttributes
		return !isRefusing
	}

	@Implementation
	fun getPreferredMixerAttributes(
		attributes: AudioAttributes,
		device: AudioDeviceInfo,
	): AudioMixerAttributes? = granted.takeIf { attributes == askedWith && device.type == askedFor?.type }

	@Implementation
	fun clearPreferredMixerAttributes(
		attributes: AudioAttributes,
		device: AudioDeviceInfo,
	): Boolean {
		givenBack++
		givenBackFor = attributes to device
		granted = null
		return true
	}

	var askedFor: AudioDeviceInfo? = null
	var givenBackFor: Pair<AudioAttributes, AudioDeviceInfo>? = null
}
