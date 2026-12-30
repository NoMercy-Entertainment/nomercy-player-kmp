// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.subtitles

import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.TimeUpdate
import tv.nomercy.player.core.ports.SubtitleTrack
import tv.nomercy.player.testing.FakeFetcher
import tv.nomercy.player.testing.FakeVideoBackend
import tv.nomercy.player.video.NMVideoPlayer
import kotlin.test.Test
import kotlin.test.assertEquals

class KnownSkippedRegionTest {
	// events-and-options/skipped-region
	@Test
	fun crossingAWholeCueBetweenTicksAnnouncesItsStartThenItsEnd() =
		runTest {
			val backend = FakeVideoBackend()
			val file = "WEBVTT\n\n00:00:01.100 --> 00:00:01.200\nBell\n"
			val fetcher = FakeFetcher().respondWith(body = file)
			val player = NMVideoPlayer(backend, backend, scope = backgroundScope, fetcher = fetcher)
			player.setup()
			val events = mutableListOf<String>()
			player.on(CoreEvents.CueEnter) { events += "start ${it.text}" }
			player.on(CoreEvents.CueExit) { events += "end ${it.text}" }
			val track = SubtitleTrack(id = "en", language = "en", label = "English", url = "https://example.com/film.vtt")
			player.subtitle(track)
			runCurrent()
			assertEquals(listOf(track.url), fetcher.calls.map { it.url })

			player.emit(CoreEvents.Time, TimeUpdate(1.0, 10.0, 10.0))
			assertEquals(emptyList(), events)
			player.emit(CoreEvents.Time, TimeUpdate(1.25, 10.0, 12.5))

			assertEquals(listOf("start Bell", "end Bell"), events)
		}
}
