// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.subtitles

import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.TimeUpdate
import tv.nomercy.player.core.ports.SubtitleTrack
import tv.nomercy.player.testing.FakeFetcher
import tv.nomercy.player.testing.FakeVideoBackend
import tv.nomercy.player.video.NMVideoPlayer
import kotlin.test.Test
import kotlin.test.assertEquals

class KnownSubtitleSeekTest {
	// seek/subtitle-reset
	@Test
	fun seekingPastACueClearsItBeforeTheNextClockTick() =
		runTest {
			val fetcher = FakeFetcher().respondWith(body = "WEBVTT\n\n00:00:01.000 --> 00:00:03.000\nOpen the gate.\n")
			val backend = FakeVideoBackend()
			val player = NMVideoPlayer(backend, backend, scope = backgroundScope, fetcher = fetcher)
			player.setup()
			val lines = mutableListOf<List<String>>()
			player.on(CoreEvents.SubtitleCue) { change -> lines += change.cues.map { it.text } }
			player.subtitle(SubtitleTrack(id = "en", language = "en", label = "English", url = "https://example.com/film.vtt"))
			yield()
			player.emit(CoreEvents.Time, TimeUpdate(time = 1.5, duration = 60.0, percentage = 2.5))
			assertEquals(listOf("Open the gate."), lines.last())

			player.time(30.0)

			assertEquals(emptyList(), lines.last())
		}
}
