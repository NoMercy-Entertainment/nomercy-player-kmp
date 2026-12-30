// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import tv.nomercy.player.core.controllers.InMemoryStorage
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.core.ports.MpvVideoBackend
import tv.nomercy.player.core.ports.VideoFrameSink
import tv.nomercy.player.testing.TestItem
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertTrue

private const val WIDTH = 64
private const val HEIGHT = 48
private const val FRAMES_PER_SECOND = 10
private const val NEUTRAL = 128
private const val WHITE = 235

class RestClipJvmTest : VideoFrameSink {
	private val greens = CopyOnWriteArrayList<Int>()

	override fun format(
		width: Int,
		height: Int,
	) = Unit

	override fun display(picture: ByteBuffer) {
		greens += picture.get(1).toInt() and 255
	}

	// seek/clipped-video
	@Test
	fun seekingWithinAHeldClipNeverShowsTheFollowingScene() =
		runBlocking {
			val file = Files.createTempFile("clip", ".y4m")
			val engine = MpvVideoBackend()
			val player = NMVideoPlayer(engine, engine, storage = InMemoryStorage())
			try {
				writeScenes(file)
				player.setup()
				engine.videoFrameSink(this@RestClipJvmTest)
				player.load(TestItem("clip", url = file.toAbsolutePath().toString()))
				withTimeout(8_000L) {
					while (engine.duration() < 5.0) delay(10)
					player.playSegment(SegmentBoundary("scene", "intro", 1.0, 4.0), SegmentEndBehaviour.Hold)
					while (greens.lastOrNull() !in 50..90) delay(10)
					greens.clear()
					player.time(3.2)
					player.play()
					while (player.playState() != PlayState.PAUSED) delay(10)
				}
				assertTrue(greens.any { it in 120..150 }, "target scene missing: ${greens.distinct()}")
				assertTrue(greens.none { it > 200 }, "white scene beyond the cut: ${greens.distinct()}")
			} finally {
				player.dispose()
				engine.release()
				Files.delete(file)
			}
		}

	// Two grays distinguish the start and seek target. White starts at the exclusive end of the clip.
	private fun writeScenes(file: Path) {
		Files.newOutputStream(file).use { output ->
			output.write("YUV4MPEG2 W$WIDTH H$HEIGHT F$FRAMES_PER_SECOND:1 Ip A1:1 C420jpeg\n".encodeToByteArray())
			for (shade in listOf(16, 76, 76, NEUTRAL, WHITE, WHITE)) {
				repeat(FRAMES_PER_SECOND) {
					output.write("FRAME\n".encodeToByteArray())
					output.write(ByteArray(WIDTH * HEIGHT) { shade.toByte() })
					output.write(ByteArray(WIDTH * HEIGHT / 2) { NEUTRAL.toByte() })
				}
			}
		}
	}
}
