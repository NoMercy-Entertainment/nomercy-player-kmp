// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import android.media.AudioDeviceInfo
import android.media.AudioFormat
import tv.nomercy.player.core.ports.AudioOutputResult
import kotlin.test.Test
import kotlin.test.assertEquals

class OutputFormatTest {
	@Test
	fun theOutputListAndFormatCheckUseTheSameKinds() {
		val kinds =
			mapOf(
				AudioDeviceInfo.TYPE_BUILTIN_SPEAKER to SoundOutputType.SPEAKER,
				AudioDeviceInfo.TYPE_WIRED_HEADSET to SoundOutputType.HEADPHONES,
				AudioDeviceInfo.TYPE_WIRED_HEADPHONES to SoundOutputType.HEADPHONES,
				AudioDeviceInfo.TYPE_BLUETOOTH_A2DP to SoundOutputType.BLUETOOTH,
				AudioDeviceInfo.TYPE_BLE_HEADSET to SoundOutputType.BLUETOOTH,
				AudioDeviceInfo.TYPE_USB_DEVICE to SoundOutputType.USB,
				AudioDeviceInfo.TYPE_HDMI_EARC to SoundOutputType.HDMI,
				AudioDeviceInfo.TYPE_UNKNOWN to SoundOutputType.UNKNOWN,
			)
		assertEquals(kinds, kinds.mapValues { (type, _) -> outputKind(type) })
	}

	@Test
	fun onlyAnExplicitlyUnsupportedBitstreamIsRefused() {
		val pcm = AudioFormat.ENCODING_PCM_16BIT
		val encoded = AudioFormat.ENCODING_AC3
		assertEquals(AudioOutputResult.FORMAT_UNSUPPORTED, formatChoice(encoded, intArrayOf(pcm)))
		assertEquals(AudioOutputResult.ACCEPTED, formatChoice(encoded, intArrayOf(encoded)))
		assertEquals(AudioOutputResult.ACCEPTED, formatChoice(encoded, intArrayOf()))
		assertEquals(AudioOutputResult.ACCEPTED, formatChoice(pcm, intArrayOf(encoded)))
	}
}
