// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import android.media.AudioFormat
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class PassthroughProbeTest {
	private fun asked(encoding: Int): PassthroughProbe {
		val seen = mutableListOf<PassthroughProbe>()
		passthroughAccepted(encoding) {
			seen += it
			true
		}
		return seen.single()
	}

	@Test
	fun theProbeCarriesARateAndAChannelMask() {
		val format = asked(AudioFormat.ENCODING_AC3)
		assertEquals(48_000, format.sampleRate)
		assertNotEquals(0, format.channelMask)
	}

	@Test
	fun losslessEncodingsAskAboutSevenPointOne() {
		assertEquals(AudioFormat.CHANNEL_OUT_7POINT1_SURROUND, asked(AudioFormat.ENCODING_DOLBY_TRUEHD).channelMask)
	}

	@Test
	fun lossyEncodingsAskAboutFivePointOne() {
		assertEquals(AudioFormat.CHANNEL_OUT_5POINT1, asked(AudioFormat.ENCODING_E_AC3).channelMask)
	}

	@Test
	fun aSinkThatNeedsTheFullFormatAnswersOnlyToIt() {
		assertTrue(passthroughAccepted(AudioFormat.ENCODING_AC3) { it.sampleRate == 48_000 && it.channelMask != 0 })
		assertFalse(passthroughAccepted(AudioFormat.ENCODING_AC3) { it.sampleRate == 0 })
	}
}
