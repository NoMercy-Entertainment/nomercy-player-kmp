// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.chrome.menus

import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.ports.SubtitleTrack
import tv.nomercy.player.video.NMVideoPlayer
import tv.nomercy.player.video.ui.chrome.RecordingVideoBackend
import kotlin.test.Test
import kotlin.test.assertEquals

class SubtitleTracksTest {
	// subtitles/list-names-and-order-same-as-native
	@Test
	fun captionRowsKeepTheirOrderAndNameTheLanguageAndVariant() =
		runTest {
			val backend =
				object : RecordingVideoBackend() {
					override fun subtitleTracks(): List<SubtitleTrack> =
						listOf(
							SubtitleTrack("nl-full", "nl", "full"),
							SubtitleTrack("en-sign", "en", "sign"),
							SubtitleTrack("en-full", "en", "full"),
						)
				}
			val player = NMVideoPlayer(backend)
			player.setup(PlayerConfig())
			try {
				val rows = player.subtitles().mapIndexed { index, track -> subtitleLabel(track, index, "en") }
				assertEquals(listOf("Dutch (Full)", "English (Signs)", "English (Full)"), rows)
				val translated = player.subtitles().mapIndexed { index, track -> subtitleLabel(track, index, "nl") }
				assertEquals(listOf("Nederlands (Volledig)", "Engels (Tekens)", "Engels (Volledig)"), translated)
			} finally {
				player.dispose()
			}
		}

	// subtitles/stream-track-without-language-labeled
	@Test
	fun untaggedStreamRowsKeepUsefulNamesOrShowTheirTrackNumber() {
		val unnamed = SubtitleTrack("stream-2", "", "", format = "vtt")
		val named = SubtitleTrack("stream-3", "und", "Commentary")
		assertEquals("Track 2", subtitleLabel(unnamed, 1, "en"))
		assertEquals("Commentary", subtitleLabel(named, 2, "en"))
	}
}
