// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private const val SIGNAL = "aevalsrc=0.5*sin(2*PI*440*t)*if(between(t\\,5\\,9)\\,1\\,0.01):d=12:s=48000"
private const val LEVEL = "af-metadata/level/lavfi.astats.Overall.RMS_level"
private const val METER = "@level:lavfi=[astats=metadata=1:reset=1]"
private const val SAMPLE_RATE = 48_000
private const val TABLE_SIZE = 18

class RestAudioJvmTest {
	// seek/flac-table
	@Test
	fun aFlacSeekTableSupportsForwardAndBackwardListening() =
		playback {
			val song = generate("song.flac", "-f", "lavfi", "-i", SIGNAL)
			addSeekPoint(song)
			startAudio(song.absolutePath)
			seekToSound(6.0, loud = true)
			seekToSound(2.0, loud = false)
		}

	// seek/mp3-tail
	@Test
	fun jumpingToAnUnloadedEndingKeepsTheFullDuration() =
		playback(shortReadAhead + mapOf("cache" to "yes", "demuxer-max-bytes" to "128KiB")) {
			val song = generate("song.mp3", "-f", "lavfi", "-i", "sine=duration=60", "-b:a", "192k")
			startAudio(song.absolutePath)
			val duration = engine.duration()
			assertTrue(duration in 59.9..60.2, duration.toString())
			val frontier = engine.buffered()
			assertTrue(frontier > engine.currentTime() && frontier < 57, "loaded $frontier")
			engine.currentTime(58.0)
			expect("last audio") { audioTime() > 58.2 }
			assertEquals(duration, engine.duration(), 0.05)
			expect("end of recording") { ended }
			assertEquals(duration, engine.duration(), 0.05)
		}

	// seek/raw-aac
	@Test
	fun seekingInRawAudioPlaysTheRequestedSamples() =
		playback {
			val song = generate("song.aac", "-f", "lavfi", "-i", SIGNAL, "-b:a", "128k")
			startAudio(song.absolutePath)
			seekToSound(6.0, loud = true)
		}

	private suspend fun RestPlayback.startAudio(url: String) {
		engine.setAudioFilter(METER)
		engine.load(url, LoadOptions(autoplay = true))
		expect("initial sound") { audioTime() > 0.1 }
	}

	private suspend fun RestPlayback.seekToSound(
		second: Double,
		loud: Boolean,
	) {
		engine.currentTime(second)
		expect("audio after seek") { audioTime() in second + 0.25..second + 1.5 }
		val level = assertNotNull(engine.property(LEVEL)?.toDoubleOrNull(), engine.property("af-metadata/level"))
		assertTrue(if (loud) level > -20 else level < -35, "level=$level at ${audioTime()}")
	}

	// start/audio-only-hls
	@Test
	fun musicStartsFromAnAudioOnlyVariantLadder() =
		playback {
			val master = StringBuilder("#EXTM3U\n")
			for (rate in listOf(64_000, 128_000)) {
				generate(
					"$rate.m3u8",
					"-f",
					"lavfi",
					"-i",
					"sine=duration=5",
					"-b:a",
					rate.toString(),
					"-hls_time",
					"1",
				)
				master.append("#EXT-X-STREAM-INF:BANDWIDTH=$rate,CODECS=\"mp4a.40.2\"\n$rate.m3u8\n")
			}
			directory.resolve("music.m3u8").writeText(master.toString())
			RestStream(directory).use { stream ->
				startAudio("${stream.address}/music.m3u8")
				expect("music advances") { audioTime() > 1.0 }
				assertTrue(engine.audioTracks().isNotEmpty())
				assertEquals(null, engine.videoSize())
				assertTrue(frames.none { it >= 0 })
			}
		}

	// line/audio-late
	@Test
	fun pictureAndLateAudioAdvanceTogether() =
		playback {
			val film = movie()
			val delayed =
				generate(
					"delayed.mp4",
					"-i",
					film.absolutePath,
					"-itsoffset",
					"3",
					"-i",
					film.absolutePath,
					"-map",
					"0:v",
					"-map",
					"1:a",
					"-c",
					"copy",
					"-shortest",
				)
			open(delayed, LoadOptions(autoplay = true))
			expect("picture before sound") { 1 in frames }
			expect("audio catches up") { audioTime() in 3.0..3.99 && frames.last() == 3 }
			expect("both continue") { audioTime() in 5.0..5.99 && frames.last() == 5 }
		}

	// Replace part of the encoder's padding with one real FLAC seek point, preserving all frame offsets.
	private fun addSeekPoint(song: File) {
		val probe =
			ProcessBuilder(
				"ffprobe",
				"-v",
				"error",
				"-show_entries",
				"packet=pts,duration,pos",
				"-of",
				"csv=p=0",
				song.absolutePath,
			).redirectError(ProcessBuilder.Redirect.INHERIT).start()
		if (!probe.waitFor(10, TimeUnit.SECONDS)) {
			probe.destroyForcibly()
			error("FLAC packet scan timed out")
		}
		check(probe.exitValue() == 0)
		val packets =
			probe.inputStream.bufferedReader().useLines { lines ->
				lines.map { line -> line.split(',').map(String::toLong) }.toList()
			}
		val (sample, length, offset) = packets.first { it.first() >= SAMPLE_RATE * 4 }
		val bytes = song.readBytes()
		val data = ByteBuffer.wrap(bytes)
		check(data.int == 0x664c6143)
		while (data.get(data.position()).toInt() >= 0) {
			val size = data.int and 0xffffff
			data.position(data.position() + size)
		}
		val padding = data.int
		check(padding ushr 24 == 0x81)
		data.position(data.position() - Int.SIZE_BYTES)
		data.putInt((3 shl 24) + TABLE_SIZE)
		data.putLong(sample).putLong(offset - packets.first().last()).putShort(length.toShort())
		data.putInt(padding - TABLE_SIZE - Int.SIZE_BYTES)
		song.writeBytes(bytes)
	}
}
