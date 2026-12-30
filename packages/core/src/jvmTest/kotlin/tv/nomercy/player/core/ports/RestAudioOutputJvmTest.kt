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
import tv.nomercy.player.core.natives.libmpv.LibMpv
import tv.nomercy.player.core.natives.libmpv.MpvHandle
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val SAMPLE_RATE = 48_000
private const val TONE = 440
private const val TIMEOUT_MS = 15_000L
private const val END = "eof-reached"
private const val OPUS = "libopus"
private const val WAVE = "wav"
private const val MP3 = "mp3"

// Replace the speaker only. The engine still owns loading, decoding, speed and end of playback.
internal class RecordingOutput(
	private val output: File? = null,
	private val library: LibMpv = LibMpv.load(),
) : LibMpv by library {
	override fun mpv_initialize(handle: MpvHandle): Int {
		val options = output?.let(::capture) ?: mapOf("ao" to "null", "vo" to "null")
		for ((name, value) in options) {
			check(library.mpv_set_option_string(handle, name, value) == 0) { name }
		}
		return library.mpv_initialize(handle)
	}

	private fun capture(file: File) =
		mapOf(
			"ao" to "pcm",
			"ao-pcm-file" to file.absolutePath,
			"ao-pcm-waveheader" to "no",
			"audio-format" to "s16",
			"audio-samplerate" to SAMPLE_RATE.toString(),
			"audio-channels" to "mono",
			"vid" to "no",
		)
}

internal fun encodeSound(
	source: File,
	vararg options: String,
) {
	val encoder =
		ProcessBuilder("ffmpeg", "-nostdin", "-v", "error", *options, source.absolutePath)
			.redirectError(ProcessBuilder.Redirect.INHERIT)
			.start()
	try {
		val finished = encoder.waitFor(TIMEOUT_MS, TimeUnit.MILLISECONDS)
		check(finished && encoder.exitValue() == 0) { "Encoding ${source.name} failed" }
	} finally {
		encoder.destroyForcibly()
	}
}

abstract class AudioOutputRig {
	@get:Rule
	val files = TemporaryFolder()

	protected fun tone(
		suffix: String,
		vararg options: String,
	): File {
		val source = File(files.root, "tone.$suffix")
		val signal = "sine=frequency=$TONE:sample_rate=$SAMPLE_RATE:duration=1"
		encodeSound(source, "-f", "lavfi", "-i", signal, *options)
		return source
	}

	protected fun decode(
		source: File,
		speed: Double? = null,
		configure: suspend MpvVideoBackend.() -> Unit = {},
	): ShortArray {
		val output = files.newFile()
		val engine = MpvVideoBackend(RecordingOutput(output), witness = null)
		try {
			runBlocking {
				withTimeout(TIMEOUT_MS) {
					if (speed != null) engine.playbackRate(speed)
					engine.load(source.absolutePath, LoadOptions(autoplay = false))
					while (engine.duration() <= 0) delay(5)
					engine.play()
					engine.configure()
					engine.waitForOutputToFinish()
				}
			}
		} finally {
			engine.release()
		}
		val samples = ByteBuffer.wrap(output.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
		return ShortArray(samples.remaining()).also { samples.get(it) }
	}

	protected fun assertCompleteTone(samples: ShortArray) {
		assertEquals(SAMPLE_RATE, samples.size, "decoded frames")
		val window = SAMPLE_RATE / 20
		for (start in samples.indices step window) {
			val crossings = (start + 1 until start + window).count { samples[it - 1] <= 0 && samples[it] > 0 }
			assertEquals(TONE / 20.0, crossings.toDouble(), 1.0, "cycles at frame $start")
			assertTrue((start until start + window).maxOf { abs(samples[it].toInt()) } > 1000, "quiet at $start")
		}
	}
}

class RestAudioOutputJvmTest : AudioOutputRig() {
	// sound/aac-rate
	@Test
	fun aHalfRateAacCoreWithFrequencyDoublingKeepsItsDurationAndPitch() {
		val source = tone("m4a", "-ar", "24000")
		val bytes = source.readBytes()
		// In the mono AAC configuration the SBR sync extension follows the 24 kHz core.
		val config = byteArrayOf(0x13, 0x08, 0x56, 0xe5.toByte(), 0)
		val offset = (0..bytes.size - config.size).single { start -> config.indices.all { bytes[start + it] == config[it] } }
		bytes[offset + config.lastIndex] = 0x98.toByte()
		source.writeBytes(bytes)
		val samples = decode(source) { assertEquals("48000", property("audio-params/samplerate")) }
		assertEquals(SAMPLE_RATE.toDouble(), samples.size.toDouble(), 2048.0)
		val cycles = (SAMPLE_RATE / 4 until SAMPLE_RATE * 3 / 4).count { samples[it - 1] <= 0 && samples[it] > 0 }
		assertEquals(TONE / 2.0, cycles.toDouble(), 1.0)
	}

	// sound/flac
	@Test
	fun flacPlaysThroughTheLastFrame() {
		assertCompleteTone(decode(tone("flac")))
	}

	// sound/opus
	@Test
	fun opusPlaysThroughTheLastFrame() {
		assertCompleteTone(decode(tone("ogg", "-c:a", OPUS)))
	}

	// sound/ogg-header
	@Test
	fun anotherOpusHeaderMidSongDoesNotInterruptTheTone() {
		val source = tone("ogg", "-c:a", OPUS, "-page_duration", "200000")
		source.writeBytes(repeatOpusHeader(source.readBytes()))
		assertCompleteTone(decode(source))
	}

	// sound/rapid-speed
	@Test(timeout = 2 * TIMEOUT_MS)
	fun rapidRateChangesStillReachTheEndWithSound() {
		val source = tone(WAVE, "-af", "aloop=loop=3:size=$SAMPLE_RATE")
		val engine = MpvVideoBackend(RecordingOutput(), witness = null)
		try {
			runBlocking {
				withTimeout(TIMEOUT_MS) {
					engine.load(source.absolutePath, LoadOptions(autoplay = true))
					while (engine.currentTime() < 0.25) delay(5)
					engine.changeSpeedRepeatedly()
					val after = engine.currentTime()
					assertTrue(after < 3.0, "speed changes finished at $after")
					engine.waitForOutputToFinish()
					assertEquals(4.0, engine.currentTime(), 0.05)
				}
			}
		} finally {
			engine.release()
		}
	}

	private fun MpvVideoBackend.changeSpeedRepeatedly() {
		repeat(20) {
			playbackRate(0.75)
			playbackRate(1.5)
		}
		assertEquals(1.5, playbackRate())
		assertEquals("no", property(END))
	}

	// sound/container-audio
	@Test
	fun opusInAVideoContainerRemainsAudible() {
		assertCompleteTone(decode(tone("mkv", "-f", "lavfi", "-i", "color=s=32x32:d=1", "-c:v", "ffv1", "-c:a", OPUS)))
	}

	// sound/trim
	@Test
	fun decoderDelayAndEndPaddingAddNoFrames() {
		assertCompleteTone(decode(tone(MP3, "-c:a", "libmp3lame")))
	}

	// sound/mp3-padding
	@Test
	fun displayedDurationOmitsEncoderPadding() {
		decode(tone(MP3)) { assertEquals(1.0, duration(), 1.0 / SAMPLE_RATE) }
	}

	// sound/wav-padding
	@Test
	fun oddMetadataAndTrailingBytesNeverReachTheSpeaker() {
		val source = tone(WAVE, "-bitexact")
		val original = source.readBytes()
		check(String(original, 36, 4, Charsets.US_ASCII) == "data")
		val junk = "JUNK".toByteArray() + byteArrayOf(3, 0, 0, 0, 1, 2, 3, 0)
		val wave = original.copyOfRange(0, 36) + junk + original.copyOfRange(36, original.size)
		ByteBuffer.wrap(wave).order(ByteOrder.LITTLE_ENDIAN).putInt(4, wave.size - 8)
		source.writeBytes(wave + ByteArray(2048) { 0x7f })
		assertCompleteTone(decode(source))
	}

	// sound/mp3-damaged-index
	@Test
	fun aShortSeekTableStillLetsTheSongPlay() {
		val source = tone(MP3, "-id3v2_version", "0", "-b:a", "128k")
		val bytes = source.readBytes()
		check(String(bytes, 21, 4, Charsets.US_ASCII) == "Info")
		check(bytes[28].toInt() and 4 != 0)
		// At 48 kHz a 32 kb/s frame holds 96 bytes. The 100-byte table starts at byte 37.
		val firstFrame = 384
		check(bytes[2].toInt() and 0xff == 0x94)
		bytes[2] = 0x14
		source.writeBytes(bytes.copyOf(96) + bytes.copyOfRange(firstFrame, bytes.size))
		val samples = decode(source)
		assertTrue(samples.size >= SAMPLE_RATE)
		assertTrue(samples.count { abs(it.toInt()) > 1000 } > SAMPLE_RATE * 0.75)
	}

	// sound/pitch-default
	@Test
	fun videoPreservesPitchByDefault() {
		decode(tone(WAVE)) { assertEquals("yes", property("audio-pitch-correction")) }
	}

	// sound/pitch-audible
	@Test
	fun fasterPlaybackKeepsTheSamePitch() {
		val samples = decode(tone(WAVE), speed = 1.5)
		assertEquals(SAMPLE_RATE / 1.5, samples.size.toDouble(), SAMPLE_RATE * 0.05)
		val middle = samples.size / 2
		val window = SAMPLE_RATE / 4
		val cycles = (middle until middle + window).count { samples[it - 1] <= 0 && samples[it] > 0 }
		assertEquals(TONE / 4.0, cycles.toDouble(), 1.0)
	}
}

private suspend fun MpvVideoBackend.waitForOutputToFinish() {
	while (property(END) != "yes" || property("pause") != "yes") delay(5)
}

// Keep the sequence and granule so only the extra packet can interrupt audio.
private fun repeatOpusHeader(song: ByteArray): ByteArray {
	val header = song.copyOfRange(28, 47)
	check(header.decodeToString(0, 8) == "OpusHead")
	var start = 0
	repeat(4) { start = song.nextPage(start) }
	val end = song.nextPage(start)
	val packetTable = start + 27
	val payload = packetTable + song[packetTable - 1].toInt()
	val page =
		song.copyOfRange(start, packetTable) + header.size.toByte() +
			song.copyOfRange(packetTable, payload) + header + song.copyOfRange(payload, end)
	page[26]++
	val fields = ByteBuffer.wrap(page).order(ByteOrder.LITTLE_ENDIAN)
	fields.putInt(22, 0)
	fields.putInt(22, page.oggChecksum())
	return song.copyOfRange(0, start) + page + song.copyOfRange(end, song.size)
}

private fun ByteArray.nextPage(start: Int): Int {
	check(decodeToString(start, start + 4) == "OggS")
	val table = start + 27
	val end = table + (this[table - 1].toInt() and 0xff)
	return end + (table until end).sumOf { this[it].toInt() and 0xff }
}

private fun ByteArray.oggChecksum(): Int {
	var checksum = 0
	for (byte in this) {
		checksum = checksum xor (byte.toInt() shl 24)
		repeat(8) {
			checksum = (checksum shl 1) xor if (checksum < 0) 0x04c11db7 else 0
		}
	}
	return checksum
}
