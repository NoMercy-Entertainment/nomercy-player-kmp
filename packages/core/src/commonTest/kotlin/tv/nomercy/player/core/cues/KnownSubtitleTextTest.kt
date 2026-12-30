// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.cues

import kotlin.test.Test
import kotlin.test.assertEquals

class KnownSubtitleTextTest {
	// subtitles/indent
	@Test
	fun indentingEveryLineKeepsDialogueAndCueBreaks() {
		val pasted = FILE.lines().joinToString("\n") { line -> "  \t$line" }
		assertEquals(EXPECTED, parseVttSubtitles(pasted))
	}

	// subtitles/vtt-bom
	@Test
	fun aByteOrderMarkLeavesTheFirstCueIntact() {
		assertEquals(EXPECTED, parseVttSubtitles("\uFEFF$FILE"))
	}

	private companion object {
		const val FILE = "WEBVTT\n\n00:01.000 --> 00:02.000\nGo\nnow.\n\n00:03.000 --> 00:04.000\nWait."
		val EXPECTED = listOf(VttCue(1.0, 2.0, "Go\nnow."), VttCue(3.0, 4.0, "Wait."))
	}
}
