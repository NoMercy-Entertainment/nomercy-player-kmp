// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.exoplayer.audio.ToFloatPcmAudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val ALL_SAMPLES = 1 shl 24
private const val CHUNK = 1 shl 16

class Pcm24Test {
	private fun floats(vararg values: Float): ByteBuffer {
		val buffer: ByteBuffer = ByteBuffer.allocate(values.size * Float.SIZE_BYTES).order(ByteOrder.LITTLE_ENDIAN)
		values.forEach(buffer::putFloat)
		buffer.flip()
		return buffer
	}

	@Test
	fun every24BitSampleComesBackFromTheFloatOfTheSink() {
		val toFloat = ToFloatPcmAudioProcessor()
		toFloat.configure(AudioProcessor.AudioFormat(96_000, 1, C.ENCODING_PCM_24BIT))
		toFloat.flush(AudioProcessor.StreamMetadata.DEFAULT)
		var compared = 0
		for (first in 0 until ALL_SAMPLES step CHUNK) {
			val samples: ByteBuffer = ByteBuffer.allocate(CHUNK * PCM_24_BYTES).order(ByteOrder.LITTLE_ENDIAN)
			for (sample in first until first + CHUNK) {
				repeat(PCM_24_BYTES) { byte -> samples.put((sample shr byte * 8).toByte()) }
			}
			samples.flip()
			toFloat.queueInput(samples.duplicate().order(ByteOrder.LITTLE_ENDIAN))
			val between: ByteBuffer = toFloat.output
			assertTrue(between.holdsPcm24())
			assertEquals(samples, between.floatsToPcm24())
			compared += CHUNK
		}
		assertEquals(16_777_216, compared)
	}

	@Test
	fun aFloatBetweenTwoSamplesIsFound() {
		assertTrue(floats(0f, -1f, 0.5f).holdsPcm24())
		assertFalse(floats(0f, 1f / 3).holdsPcm24())
		assertFalse(floats(1f).holdsPcm24(), "one is louder than the loudest sample")
	}
}
