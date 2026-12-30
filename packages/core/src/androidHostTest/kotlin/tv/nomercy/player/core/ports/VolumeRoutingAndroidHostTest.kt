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
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertTrue

class VolumeRoutingAndroidHostTest {
	// sound-queue/spectrum-window-dropped-by-listener
	@Test
	fun aSecondWindowReachesTheVisualizerWhileTheFirstListenerIsBusy() {
		val processor = BiquadEqAudioProcessor()
		processor.configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT))
		processor.flush(AudioProcessor.StreamMetadata.DEFAULT)
		val entered = CountDownLatch(1)
		val release = CountDownLatch(1)
		val received = CountDownLatch(2)
		processor.graph().installFrameTap {
			entered.countDown()
			release.await(5, TimeUnit.SECONDS)
			received.countDown()
		}
		try {
			feedWindow(processor)
			assertTrue(entered.await(2, TimeUnit.SECONDS), "first frame missing")
			feedWindow(processor)
			release.countDown()
			assertTrue(received.await(2, TimeUnit.SECONDS), "the queued window was discarded")
		} finally {
			release.countDown()
			processor.reset()
		}
	}

	private fun feedWindow(processor: BiquadEqAudioProcessor) {
		val stereoFrames = 4_096
		val input = ByteBuffer.allocateDirect(stereoFrames * 4).order(ByteOrder.LITTLE_ENDIAN)
		processor.queueInput(input)
		processor.output
	}
}
