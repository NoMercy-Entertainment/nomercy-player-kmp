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
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.test.assertEquals

class RestAudioTimelineJvmTest {
	@get:Rule
	val files = TemporaryFolder()

	private fun segment(
		name: String,
		offset: Int,
		width: Int,
	) {
		val picture = "testsrc2=size=${width}x64:rate=25:duration=2"
		val sound = "sine=sample_rate=48000:duration=2:frequency="
		val inputs = listOf(picture, sound + 220, sound + 440).flatMap { listOf("-f", "lavfi", "-i", it) }
		val tracks = listOf("0:v", "1:a", "2:a").flatMap { listOf("-map", it) }
		val format = listOf("-c:v", "mpeg2video", "-c:a", "mp2", "-output_ts_offset", offset.toString())
		encodeSound(File(files.root, name), *(inputs + tracks + format).toTypedArray())
	}

	private fun playlist(): File {
		segment("first.ts", offset = 0, width = 64)
		segment("second.ts", offset = 30, width = 96)
		val source = files.newFile("program.m3u8")
		source.writeText(
			"""
			#EXTM3U
			#EXT-X-TARGETDURATION:2
			#EXTINF:2,
			first.ts
			#EXT-X-DISCONTINUITY
			#EXTINF:2,
			second.ts
			#EXT-X-ENDLIST
			""".trimIndent(),
		)
		return source
	}

	private suspend fun MpvVideoBackend.checkAlignment(
		width: Int,
		alternate: AudioTrack,
	) {
		// The second segment may keep its original timestamps or be rebased. Its frame width identifies it either way.
		while (property("width")?.toIntOrNull() != width) delay(10)
		val start = currentTime()
		for (i in 1..3) {
			while (currentTime() < start + i * 0.25) delay(10)
			assertEquals(width.toString(), property("width"))
			val difference = checkNotNull(property("avsync")?.toDoubleOrNull()) { "No audio/video clock pair at $width" }
			assertEquals(alternate.id, audioTrack()?.id)
			assertEquals(0.0, difference, 2.0 / 25, "audio/video offset at ${currentTime()}")
		}
	}

	// sound/timeline-change
	@Test(timeout = 45_000)
	fun alternateAudioStaysWithinTwoVideoFramesAcrossATimestampJump() {
		val source = playlist()
		val engine = MpvVideoBackend(RecordingOutput(), witness = null, pictureWaitMs = null)
		try {
			runBlocking {
				withTimeout(12_000) {
					engine.load(source.absolutePath, LoadOptions(autoplay = false))
					while (engine.audioTracks().size < 2) delay(10)
					val alternate = engine.audioTracks()[1]
					engine.audioTrack(alternate)
					engine.play()
					engine.checkAlignment(64, alternate)
					engine.checkAlignment(96, alternate)
				}
			}
		} finally {
			engine.release()
		}
	}
}
