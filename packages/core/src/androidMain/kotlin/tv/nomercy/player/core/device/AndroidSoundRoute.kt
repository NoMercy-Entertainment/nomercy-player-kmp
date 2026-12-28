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
import android.media.AudioManager
import android.os.Build

/** Part of every phone, and never used for a film. */
private val CALL_OUTPUTS: Set<Int> =
	setOf(
		AudioDeviceInfo.TYPE_BUILTIN_EARPIECE,
		AudioDeviceInfo.TYPE_TELEPHONY,
		AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
	)

/** Which device the sound goes to. */
internal class AndroidSoundRoute(
	private val manager: AudioManager,
	private val attributes: AudioAttributes,
	private val isBluetoothChosen: Boolean,
) {
	/** Null when nobody tells which of several outputs plays. */
	fun device(): AudioDeviceInfo? =
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
			manager.getAudioDevicesForAttributes(attributes).firstOrNull()
		} else {
			connectedDevice()
		}

	/** Tells this output from another one. When nobody tells which one plays, all that are connected name it. */
	fun name(): String? =
		(device()?.let(::listOf) ?: connectedOutputs()).map(::nameOf).takeIf { it.isNotEmpty() }?.toString()

	// The formats tell two receivers on one cable apart. The address stays out: it is private.
	private fun nameOf(device: AudioDeviceInfo): String =
		listOf(device.type, device.productName, device.encodings?.sorted(), device.channelCounts?.sorted()).toString()

	private fun connectedOutputs(): List<AudioDeviceInfo> =
		manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).filter { device -> device.type !in CALL_OUTPUTS }

	/** Older versions only say whether Bluetooth is chosen. Of several other outputs nobody tells which one plays. */
	private fun connectedDevice(): AudioDeviceInfo? {
		val (bluetooth: List<AudioDeviceInfo>, others: List<AudioDeviceInfo>) =
			connectedOutputs().partition { device -> OUTPUT_TYPES[device.type] == SoundOutputType.BLUETOOTH }
		return (if (isBluetoothChosen) bluetooth else others).singleOrNull()
	}
}
