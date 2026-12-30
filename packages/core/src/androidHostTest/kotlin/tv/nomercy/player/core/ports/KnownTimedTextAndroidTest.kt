// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import android.graphics.Typeface
import android.text.Spanned
import android.text.style.StyleSpan
import androidx.annotation.OptIn
import androidx.media3.common.text.RubySpan
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.text.CuesWithTiming
import androidx.media3.extractor.text.SubtitleParser
import androidx.media3.extractor.text.subrip.SubripParser
import androidx.media3.extractor.text.ttml.TtmlParser
import androidx.media3.extractor.text.webvtt.WebvttParser
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KnownTimedTextAndroidTest {
	// subtitles/ruby
	@Test
	fun eachReadingGuideStaysWithItsOwnCharacter() {
		val words = "<ruby>山<rt>やま</rt></ruby>と<ruby>川<rt>かわ</rt></ruby>"
		val file = "WEBVTT\n\n00:01.000 --> 00:03.000\n$words"
		val group = parse(WebvttParser(), file).single()
		val source = assertIs<Spanned>(group.cues.single().text)
		val readings =
			source.getSpans(0, source.length, RubySpan::class.java).associate { span ->
				val base = source.toString().substring(source.getSpanStart(span), source.getSpanEnd(span))
				base to span.rubyText
			}
		assertEquals(mapOf("山" to "やま", "川" to "かわ"), readings)
		val cue = ExoCueMapper.cuesOf(group.cues).single()
		assertEquals("山と川", cue.plainText)
		assertEquals(words, cue.text)
	}

	// subtitles/srt
	@Test
	fun subRipCommaFractionsAndItalicWordsReachTheApp() {
		val file = "1\r\n00:00:02,125 --> 00:00:04,750\r\nGo <i>now</i>.\r\n\r\n"
		val group = parse(SubripParser(), file).single()
		assertEquals(2_125_000L, group.startTimeUs)
		assertEquals(2_625_000L, group.durationUs)
		assertItalicWord(group)
	}

	// subtitles/vtt-styles
	@Test
	fun aStyleRuleChangesOnlyTheMatchingWordsAndNeverPrints() {
		val file =
			"""
			WEBVTT

			STYLE
			::cue(.urgent) { font-style: italic; }

			00:01.000 --> 00:02.000
			Go <c.urgent>now</c>.

			00:03.000 --> 00:04.000
			Go now.
			""".trimIndent()
		val groups = parse(WebvttParser(), file)
		assertEquals(2, groups.size)
		assertEquals(PLAIN, ExoCueMapper.cuesOf(groups.last().cues).single().text)
		assertItalicWord(groups.first())
	}

	private fun assertItalicWord(group: CuesWithTiming) {
		val source = assertIs<Spanned>(group.cues.single().text)
		val italic = source.getSpans(0, source.length, StyleSpan::class.java).single { it.style == Typeface.ITALIC }
		assertEquals(3, source.getSpanStart(italic))
		assertEquals(6, source.getSpanEnd(italic))
		val cue = ExoCueMapper.cuesOf(group.cues).single()
		assertEquals(PLAIN, cue.plainText)
		assertEquals("Go <i>now</i>.", cue.text)
	}

	// subtitles/ttml
	@Test
	fun timedXmlKeepsLineBreaksAndRejectsEmptyParagraphs() {
		assertEquals(listOf("North\nGate"), lines("North<br/>Gate"))
		assertEquals(emptyList(), lines("   "))
	}

	private fun lines(paragraph: String): List<String> {
		val document =
			"""
			<tt xmlns="http://www.w3.org/ns/ttml">
				<body><div><p begin="00:00:01.000" end="00:00:03.000">$paragraph</p></div></body>
			</tt>
			""".trimIndent()
		return parse(TtmlParser(), document).flatMap { group -> ExoCueMapper.cuesOf(group.cues).map { it.plainText } }
	}

	private fun parse(
		parser: SubtitleParser,
		file: String,
	): List<CuesWithTiming> {
		val groups = mutableListOf<CuesWithTiming>()
		parser.parse(file.encodeToByteArray(), SubtitleParser.OutputOptions.allCues()) { groups += it }
		return groups
	}

	private companion object {
		const val PLAIN = "Go now."
	}
}
