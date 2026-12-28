// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.AudioDeviceInfoBuilder
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], shadows = [UsbConverterAudioManager::class, StereoOutput::class])
class WiredOutputTest {
	private val context: Context = ApplicationProvider.getApplicationContext()
	private val system: UsbConverterAudioManager = Shadow.extract(context.getSystemService(AudioManager::class.java))

	private fun track(): AudioTrack =
		AudioTrack
			.Builder()
			.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
			.setAudioFormat(
				AudioFormat
					.Builder()
					.setEncoding(AudioFormat.ENCODING_PCM_16BIT)
					.setSampleRate(44_100)
					.setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
					.build(),
			).setBufferSizeInBytes(9_600)
			.build()

	@Test
	fun headphonesOnTheJackAreAKnownOutputThatIsNotUsb() {
		val jacks: List<Int> = listOf(AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET)

		for (jack in jacks) {
			system.output = AudioDeviceInfoBuilder.newBuilder().setType(jack).build()
			val session = BitPerfectSession(context) { throw it }
			val sound: EngineSound = session.newEngine { false }
			session.heard(sound)
			sound.file(bitDepth = 16)
			sound.decoded(PcmFormat(bitDepth = 16, sampleRateHz = 44_100, channels = 2))
			sound.built(track())

			assertEquals(BitPerfectReason.OUTPUT_NOT_USB, session.state.value.reason)
		}
	}
}
