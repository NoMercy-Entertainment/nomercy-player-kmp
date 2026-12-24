// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ass

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tv.nomercy.player.core.ports.SubtitleTrack
import tv.nomercy.player.video.item.VideoPlaylistItem
import tv.nomercy.player.video.item.WatchProgress

class AssVideoEffectSupportsTest {
	private val effect = AssVideoEffect(deviceMemoryBytes = Long.MAX_VALUE)

	private fun track(
		format: String,
		url: String = "/subtitles/en.${format.lowercase()}",
	) = SubtitleTrack(id = url, language = "en", label = "Full", format = format, url = url)

	private fun item(vararg tracks: SubtitleTrack): VideoPlaylistItem =
		object : VideoPlaylistItem {
			override val id: String = "item"
			override val url: String = "/video.m3u8"
			override val title: String? = null
			override val durationSeconds: Double? = null
			override val progress: WatchProgress? = null
			override val subtitles: List<SubtitleTrack> = tracks.toList()
		}

	@Test
	fun itemsWithNoSubtitlesOrOnlyVttSkipTheVideoEffect() {
		assertFalse(effect.supports(item()))
		assertFalse(effect.supports(item(track("vtt"))))
	}

	@Test
	fun anAssOrSsaTrackEnablesTheEffectEvenAlongsideVtt() {
		for (format in listOf("ass", "SSA")) {
			assertTrue(effect.supports(item(track("vtt"), track(format))))
		}
		assertTrue(effect.supports(item(track("vtt", url = "/en.ASS?token=test#part"))))
		assertFalse(effect.supports(item(track("vtt", url = "/en.vtt?name=fake.ass"))))
	}

	@Test
	fun thePlaylistSelectsTheVideoEffectIndependentlyForEveryItem() {
		val playlist = listOf("vtt", "ass", "vtt", "ssa").map { item(track(it)) }
		assertEquals(listOf(false, true, false, true), playlist.map(effect::supports))
	}

	@Test
	fun aDeviceWithLittleMemoryLeavesStyledSubtitlesToTheLayer() {
		val styled = item(track("ass"))
		val twoGigabyteBox = 1_982_544L * 1024
		val fourGigabyteBox = 3_497_480L * 1024

		assertFalse(AssVideoEffect(twoGigabyteBox).supports(styled))
		assertTrue(AssVideoEffect(fourGigabyteBox).supports(styled))
		assertTrue(AssVideoEffect(twoGigabyteBox, minimumMemoryBytes = 0).supports(styled))
	}
}
