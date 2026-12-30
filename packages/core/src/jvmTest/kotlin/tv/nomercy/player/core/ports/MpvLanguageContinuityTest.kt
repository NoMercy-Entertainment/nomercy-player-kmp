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
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MpvLanguageContinuityTest : AudioOutputRig() {
	@Test
	fun switchingAudioAndSidecarsKeepsBothClocksMoving() {
		val source = fixture()
		val backend = MpvVideoBackend(RecordingOutput(), witness = null)
		try {
			runBlocking {
				withTimeout(DEADLINE_MS) {
					backend.load(source.absolutePath, LoadOptions(autoplay = true, preferredAudioLanguage = "eng"))
					while (backend.currentTime() < START_SECONDS) delay(SAMPLE_MS)
					assertEquals("eng", backend.audioTrack()?.language)
					assertEquals(2, backend.subtitleTracks().size)
					for (index in listOf(1, 0, 1, 0)) switch(backend, index)
				}
			}
		} finally {
			backend.release()
		}
	}

	private suspend fun switch(
		backend: MpvVideoBackend,
		index: Int,
	) {
		val sound = backend.audioTracks()[index]
		val text = backend.subtitleTracks()[index]
		val before = clocks(backend)
		backend.audioTrack(sound)
		backend.subtitleTrack(text)
		var previous = before
		repeat(SAMPLES) {
			delay(SAMPLE_MS)
			val now = clocks(backend)
			assertTrue(abs(now.first - now.second) <= MAX_SKEW, "audio and video at $now")
			assertTrue(now.first >= previous.first - FRAME && now.second >= previous.second - FRAME, "jump $previous to $now")
			previous = now
		}
		assertTrue(previous.first > before.first && previous.second > before.second, "stalled at $before")
		assertEquals(sound.id, backend.audioTrack()?.id)
		assertEquals(text.id, backend.subtitleTrack()?.id)
	}

	private fun clocks(backend: MpvVideoBackend): Pair<Double, Double> {
		val sound = checkNotNull(backend.property("audio-pts")?.toDoubleOrNull()) { "No audio timestamp" }
		val offset = checkNotNull(backend.property("avsync")?.toDoubleOrNull()) { "No video clock" }
		return sound to sound - offset
	}

	private fun fixture(): File {
		val source = File(files.root, "clip.mkv")
		for (language in listOf("eng", "nld")) {
			files.newFile("clip.$language.srt").writeText("1\n00:00:00,000 --> 00:00:04,000\n$language\n")
		}
		encodeSound(
			source,
			"-f",
			"lavfi",
			"-i",
			"testsrc2=size=160x90:rate=25:duration=5",
			"-f",
			"lavfi",
			"-i",
			"sine=frequency=440:duration=5",
			"-f",
			"lavfi",
			"-i",
			"sine=frequency=880:duration=5",
			"-map",
			"0:v",
			"-map",
			"1:a",
			"-map",
			"2:a",
			"-metadata:s:a:0",
			"language=eng",
			"-metadata:s:a:1",
			"language=nld",
			"-c:v",
			"mpeg4",
			"-c:a",
			"aac",
		)
		return source
	}

	private companion object {
		const val DEADLINE_MS = 15_000L
		const val START_SECONDS = 0.3
		const val SAMPLE_MS = 40L
		const val FRAME = 0.04
		const val MAX_SKEW = 0.2
		const val SAMPLES = 8
	}
}
