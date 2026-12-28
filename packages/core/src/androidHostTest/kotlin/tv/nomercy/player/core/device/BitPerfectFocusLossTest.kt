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
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], shadows = [UsbConverterAudioManager::class, StereoOutput::class])
class BitPerfectFocusLossTest {
	private val context: Context = ApplicationProvider.getApplicationContext()
	private val system: UsbConverterAudioManager = Shadow.extract(context.getSystemService(AudioManager::class.java))
	private val session = BitPerfectSession(context) { throw it }
	private val sound: EngineSound = session.newEngine { false }

	private val answer: Pair<BitPerfectReason, Int> get() = session.state.value.reason to system.givenBack

	@Test
	fun aLostFocusGivesTheOutputBackAndEndsTheClaimUntilTheFocusReturns() {
		playStudioFile()
		assertEquals(BitPerfectReason.ACTIVE to 0, answer)

		session.focusLost(true)
		assertEquals(BitPerfectReason.OTHER_SOUND to 1, answer)
		sound.judgeAgain()
		assertEquals(BitPerfectReason.OTHER_SOUND to 1, answer)

		session.focusLost(false)
		assertEquals(BitPerfectReason.ACTIVE to 1, answer)
	}

	private fun playStudioFile() {
		session.heard(sound)
		sound.file(bitDepth = 24)
		sound.decoded(PcmFormat(bitDepth = 32, sampleRateHz = 96_000, channels = 2, isFloat = true))
		sound.built(studioTrack())
		sound.fadedIn()
	}

	private fun studioTrack(): AudioTrack =
		AudioTrack
			.Builder()
			.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
			.setAudioFormat(
				AudioFormat
					.Builder()
					.setEncoding(AudioFormat.ENCODING_PCM_24BIT_PACKED)
					.setSampleRate(96_000)
					.setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
					.build(),
			).setBufferSizeInBytes(9_600)
			.build()
}
