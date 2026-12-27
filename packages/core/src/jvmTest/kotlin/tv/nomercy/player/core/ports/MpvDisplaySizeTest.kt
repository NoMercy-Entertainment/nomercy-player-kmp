// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import tv.nomercy.player.core.ports.engines.MpvVideoEngineProvider
import java.nio.ByteBuffer
import kotlin.test.Test
import kotlin.test.assertEquals

// A white picture from the real libmpv: black in a corner means mpv put bars inside
// the frame, and then nobody outside it knows where the picture is.
class MpvDisplaySizeTest {
	private class CornerSink : VideoFrameSink {
		@Volatile
		var frame: Frame? = null
			private set
		private var size = VideoSize(1, 1)

		override fun format(
			width: Int,
			height: Int,
		) {
			size = VideoSize(width, height)
		}

		override fun display(picture: ByteBuffer) {
			val middle = (size.height / 2 * size.width + size.width / 2) * PIXEL_BYTES
			if (picture.isLit(middle)) frame = Frame(size, filled = picture.isLit(0))
		}

		private fun ByteBuffer.isLit(index: Int): Boolean = get(index + 1).toInt() and BYTE_MASK > HALF_LIT
	}

	private data class Frame(
		val size: VideoSize,
		val filled: Boolean,
	)

	@Test
	fun squarePixelsAreDrawnAtTheirStoredSize() = assertDrawn("640x360", aspect = "1", VideoSize(640, 360))

	@Test
	fun wideStoredPixelsAreDrawnAtTheirShownSize() = assertDrawn("720x576", aspect = "64/45", VideoSize(1024, 576))

	private fun assertDrawn(
		stored: String,
		aspect: String,
		shown: VideoSize,
	) {
		val reason: String? = MpvVideoEngineProvider.whyUnavailable()
		if (reason != null) return println("SKIPPED: libmpv unavailable — $reason")

		val engine = MpvVideoBackend()
		val sink = CornerSink()
		try {
			val frame: Frame =
				runBlocking {
					engine.videoFrameSink(sink)
					engine.load("av://lavfi:color=white:s=$stored,setsar=$aspect", LoadOptions(autoplay = true))
					withTimeout(OPEN_MS) { firstFrame(sink) }
				}
			assertEquals(Frame(shown, filled = true), frame)
			assertEquals(shown, engine.videoSize())
		} finally {
			engine.release()
		}
	}

	private suspend fun firstFrame(sink: CornerSink): Frame {
		while (true) {
			sink.frame?.let { return it }
			delay(POLL_MS)
		}
	}

	private companion object {
		const val OPEN_MS = 20_000L
		const val POLL_MS = 20L
		const val PIXEL_BYTES = 4
		const val BYTE_MASK = 0xFF
		const val HALF_LIT = 127
	}
}
