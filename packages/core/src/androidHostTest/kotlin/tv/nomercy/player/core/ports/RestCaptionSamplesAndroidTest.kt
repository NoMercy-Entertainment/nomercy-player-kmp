// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.text.SubtitleDecoderFactory
import androidx.media3.extractor.text.SubtitleDecoder
import androidx.media3.extractor.text.SubtitleOutputBuffer
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.ByteBuffer
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RestCaptionSamplesAndroidTest {
	// subtitles/boxed-vtt
	@Test
	fun boxedCaptionsChangeAtTheirSampleTimes() {
		withDecoder(MimeTypes.APPLICATION_MP4VTT) { decoder ->
			listOf("First", "Second").forEachIndexed { index, text ->
				val time = (index + 1) * SECOND
				val sample = box("vttc", box("payl", text.encodeToByteArray()))
				read(decoder, sample, time) { output ->
					assertEquals(time, output.timeUs)
					assertEquals(time, output.getEventTime(0))
					assertEquals(listOf(text), lines(output, time))
				}
			}
		}
	}

	// subtitles/mp4-text-style
	@Test
	fun aStylePastTheEndOfTheLineKeepsTheWholeLine() {
		val style = ByteBuffer.allocate(14)
		style.putShort(1).putShort(0).putShort(20)
		style.putShort(1).put(1).put(12)
		style.putInt(-1)
		val sample = byteArrayOf(0, 4) + "Stay".encodeToByteArray() + box("styl", style.array())
		withDecoder(MimeTypes.APPLICATION_TX3G) { decoder ->
			read(decoder, sample, SECOND) { output ->
				val cue = ExoCueMapper.cuesOf(output.getCues(SECOND)).single()
				assertEquals("Stay", cue.plainText)
				assertEquals("<b>Stay</b>", cue.text)
			}
		}
	}

	// subtitles/ttml-clock
	@Test
	fun frameTimesUseTheRateInTheDocument() {
		val document =
			"""
			<tt xmlns="http://www.w3.org/ns/ttml" xmlns:ttp="http://www.w3.org/ns/ttml#parameter" ttp:frameRate="25">
			  <body><div><p begin="00:00:01:10" end="00:00:02:05">Now</p></div></body>
			</tt>
			""".trimIndent()
		withDecoder(MimeTypes.APPLICATION_TTML) { decoder ->
			read(decoder, document.encodeToByteArray(), 0) { output ->
				assertEquals(emptyList(), lines(output, 1_399_999))
				assertEquals(listOf("Now"), lines(output, 1_400_000))
				assertEquals(emptyList(), lines(output, 2_200_000))
			}
		}
	}

	// subtitles/utf16
	@Test
	fun bothByteOrdersKeepAccentsAndNonLatinCharacters() {
		val source = "\uFEFF1\n00:00:01,000 --> 00:00:02,000\nCafé 雪\n\n"
		for (encoding in listOf(Charsets.UTF_16LE, Charsets.UTF_16BE)) {
			withDecoder(MimeTypes.APPLICATION_SUBRIP) { decoder ->
				read(decoder, source.toByteArray(encoding), 0) { output ->
					assertEquals(listOf("Café 雪"), lines(output, SECOND), encoding.name())
				}
			}
		}
	}

	// subtitles/closed-channel
	@Test
	fun onlyTheChosenChannelReachesTheScreen() {
		val shared = rollUp(1, "AB") + rollUp(2, "CD")
		for ((channel, expected) in mapOf(1 to "AB", 2 to "CD")) {
			withDecoder(MimeTypes.APPLICATION_CEA608, channel) { decoder ->
				read(decoder, shared, SECOND) { output -> assertEquals(listOf(expected), lines(output, SECOND)) }
			}
		}
	}

	// subtitles/roll-up
	@Test
	fun rollUpShowsEachPairBeforeTheNextLineArrives() {
		withDecoder(MimeTypes.APPLICATION_CEA608, 1) { decoder ->
			read(decoder, rollUp(1, "Go"), SECOND) { output -> assertEquals(listOf("Go"), lines(output, SECOND)) }
			read(decoder, pair('o'.code, 'd'.code), 2 * SECOND) { output ->
				assertEquals(listOf("Good"), lines(output, 2 * SECOND))
			}
		}
	}

	private fun rollUp(
		channel: Int,
		text: String,
	): ByteArray = pair(if (channel == 1) 0x14 else 0x1C, 0x25) + pair(text[0].code, text[1].code)

	private fun pair(
		first: Int,
		second: Int,
	): ByteArray {
		fun odd(value: Int): Byte = (if (value.countOneBits() % 2 == 0) value or 0x80 else value).toByte()
		return byteArrayOf(0xFC.toByte(), odd(first), odd(second))
	}

	private fun box(
		type: String,
		content: ByteArray,
	): ByteArray {
		val size = 8 + content.size
		val bytes = ByteBuffer.allocate(size)
		bytes.putInt(size).put(type.encodeToByteArray()).put(content)
		return bytes.array()
	}

	private fun lines(
		output: SubtitleOutputBuffer,
		time: Long,
	): List<String> = ExoCueMapper.cuesOf(output.getCues(time)).map { it.text }

	private fun withDecoder(
		mime: String,
		channel: Int = Format.NO_VALUE,
		check: (SubtitleDecoder) -> Unit,
	) {
		val format =
			Format
				.Builder()
				.setSampleMimeType(mime)
				.setAccessibilityChannel(channel)
				.build()
		val decoder = SubtitleDecoderFactory.DEFAULT.createDecoder(format)
		try {
			check(decoder)
		} finally {
			decoder.release()
		}
	}

	private fun read(
		decoder: SubtitleDecoder,
		sample: ByteArray,
		time: Long,
		check: (SubtitleOutputBuffer) -> Unit,
	) {
		val input = checkNotNull(decoder.dequeueInputBuffer())
		input.ensureSpaceForWrite(sample.size)
		checkNotNull(input.data).put(sample)
		input.flip()
		input.timeUs = time
		input.subsampleOffsetUs = Format.OFFSET_SAMPLE_RELATIVE
		decoder.queueInputBuffer(input)
		decoder.setPositionUs(time)
		val output =
			runBlocking {
				withTimeout(2_000) {
					var result = decoder.dequeueOutputBuffer()
					while (result == null) {
						delay(1)
						result = decoder.dequeueOutputBuffer()
					}
					result
				}
			}
		try {
			check(output)
		} finally {
			output.release()
		}
	}

	private companion object {
		const val SECOND = 1_000_000L
	}
}
