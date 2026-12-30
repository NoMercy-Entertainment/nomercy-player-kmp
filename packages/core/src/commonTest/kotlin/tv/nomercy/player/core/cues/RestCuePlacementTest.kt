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

class RestCuePlacementTest {
	// subtitles/invalid-placement
	@Test
	fun invalidPercentagesLeaveTheCaptionAndItsAlignmentIntact() {
		val source = "WEBVTT\n\n00:01.000 --> 00:03.000 line:101% size:-1% align:end\nStay here"
		val expected = VttCue(1.0, 3.0, "Stay here", VttCueSettings(alignment = "end"))
		assertEquals(listOf(expected), parseVttSubtitles(source))
	}
}
