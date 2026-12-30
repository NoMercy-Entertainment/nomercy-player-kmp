// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ass

import tv.nomercy.libass.FontSources
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SubtitleOptionsTest {
	@Test
	fun extraFontsFollowTheTrackFontsWithoutDuplicates() {
		val first = "https://example.com/first.ttf"
		val second = "https://example.com/second.ttf"
		val track = FontSources(urls = listOf(first))
		assertEquals(listOf(first), FontRequests().sources(track).urls)
		val options = AssSubtitlesOptions(fonts = listOf(first, second))
		assertEquals(listOf(first, second), FontRequests(options).sources(track).urls)
	}

	@Test
	fun theFontLimitBoundsSimultaneousDownloads() {
		assertEquals(2, FontRequests().downloads.availablePermits)
		val options = AssSubtitlesOptions(fontFetchConcurrency = 1)
		val downloads = FontRequests(options).downloads
		assertTrue(downloads.tryAcquire())
		assertFalse(downloads.tryAcquire())
		downloads.release()
	}
}
