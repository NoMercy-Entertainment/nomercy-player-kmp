// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.music.ui

import kotlin.test.Test
import kotlin.test.assertEquals

class FormatTimeTest {
	@Test
	fun onlyAnEndlessStreamShowsLive() {
		val ended = MusicChromeState(timeSeconds = 120.0, durationSeconds = 120.0)
		assertEquals("2:00", ended.durationLabel())
		assertEquals("2:00", ended.copy(timeSeconds = 30.0).durationLabel())
		assertEquals("0:00", ended.copy(durationSeconds = Double.NaN).durationLabel())
		assertEquals("0:00", ended.copy(durationSeconds = 0.0).durationLabel())
		val stream = ended.copy(durationSeconds = Double.POSITIVE_INFINITY)
		assertEquals("Live", stream.durationLabel())
		assertEquals("Direct", stream.durationLabel("Direct"))
	}

	@Test
	fun aSongIsMinutesAndSeconds() {
		assertEquals("3:12", formatTime(192.9))
	}

	@Test
	fun anHourOrMoreCarriesTheHoursField() {
		assertEquals("1:02:05", formatTime(3725.0))
	}

	@Test
	fun anUnknownLengthIsZeroRatherThanTheLargestNumber() {
		// A live stream reports an infinite duration; Infinity.toLong() is Long.MAX_VALUE.
		assertEquals("0:00", formatTime(Double.POSITIVE_INFINITY))
		assertEquals("0:00", formatTime(Double.NaN))
		assertEquals("0:00", formatTime(-1.0))
	}
}
