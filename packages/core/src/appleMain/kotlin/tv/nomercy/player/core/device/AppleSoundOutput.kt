// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import platform.AVFAudio.AVAudioSessionPortBluetoothA2DP
import platform.AVFAudio.AVAudioSessionPortBluetoothHFP
import platform.AVFAudio.AVAudioSessionPortBluetoothLE
import platform.AVFAudio.AVAudioSessionPortBuiltInReceiver
import platform.AVFAudio.AVAudioSessionPortBuiltInSpeaker
import platform.AVFAudio.AVAudioSessionPortHDMI
import platform.AVFAudio.AVAudioSessionPortHeadphones
import platform.AVFAudio.AVAudioSessionPortLineOut
import platform.AVFAudio.AVAudioSessionPortUSBAudio

private val PORT_TYPES: Map<String?, SoundOutputType> =
	mapOf(
		AVAudioSessionPortBuiltInSpeaker to SoundOutputType.SPEAKER,
		AVAudioSessionPortBuiltInReceiver to SoundOutputType.SPEAKER,
		AVAudioSessionPortHeadphones to SoundOutputType.SPEAKER,
		AVAudioSessionPortLineOut to SoundOutputType.SPEAKER,
		AVAudioSessionPortHDMI to SoundOutputType.HDMI,
		AVAudioSessionPortUSBAudio to SoundOutputType.USB,
		AVAudioSessionPortBluetoothA2DP to SoundOutputType.BLUETOOTH,
		AVAudioSessionPortBluetoothLE to SoundOutputType.BLUETOOTH,
		AVAudioSessionPortBluetoothHFP to SoundOutputType.BLUETOOTH,
	)

/** Apple passes no encoded sound on by name, so passthrough stays not known. */
internal fun appleSoundOutput(route: AppleRoute): SoundOutputFacts {
	val notTold = HostAnswer.NotKnown(ReasonCode.SYSTEM_NO_ANSWER)
	// With spatial audio on, more channels than these are heard, and the system does not say how many.
	val channels: Int? = route.maxChannels.takeIf { it > 0 && !route.isSpatial }
	return SoundOutputFacts(
		type = route.port?.let(PORT_TYPES::get) ?: SoundOutputType.UNKNOWN,
		passthrough = notTold,
		maxChannels = soundAnswer("maximumOutputNumberOfChannels", channels),
		sampleRatesHz = notTold,
		bitPerfectRatesHz = notTold,
		mixerRateHz = soundAnswer("AVAudioSession.sampleRate", route.sampleRateHz.takeIf { it > 0 }),
		mixChannels = soundAnswer("outputNumberOfChannels", route.mixChannels.takeIf { it > 0 }),
	)
}

private fun <T : Any> soundAnswer(
	question: String,
	value: T?,
): HostAnswer<T> =
	value?.let { HostAnswer.Known(it, Proof.Asked(question, "$it")) }
		?: HostAnswer.NotKnown(ReasonCode.SYSTEM_NO_ANSWER)
