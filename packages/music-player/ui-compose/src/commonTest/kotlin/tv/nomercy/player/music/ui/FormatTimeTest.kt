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
