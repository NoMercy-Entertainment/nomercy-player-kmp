// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.music

import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.player.PlayState
import kotlin.test.Test
import kotlin.test.assertEquals

class StartPlaybackTest {
	// picture/album-will-not-play
	@Test
	fun choosingAnAlbumStartsItsOpeningTrackInsteadOfTheOldQueue() =
		runTest {
			val backend = SilentBackend()
			val player = NMMusicPlayer(backend, scope = backgroundScope)
			val opening = Track("opening", "https://example.com/opening.flac")
			val album = listOf(opening, Track("closing", "https://example.com/closing.flac"))
			player.setup()
			player.ready().await()
			player.queue(listOf(Track("previous", "https://example.com/previous.flac")))
			player.play()
			player.pause()
			val heard = mutableListOf<String>()
			player.on(CoreEvents.Playing) { heard += backend.loadedUrls.last() }

			player.queue(album)
			player.item(opening.id, true)
			testScheduler.runCurrent()

			assertEquals(listOf(opening.url), heard)
			assertEquals(PlayState.PLAYING, player.playState())
		}
}
