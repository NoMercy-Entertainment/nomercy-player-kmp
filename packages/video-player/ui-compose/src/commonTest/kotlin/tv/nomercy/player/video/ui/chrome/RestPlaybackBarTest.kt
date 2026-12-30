// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.chrome

import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.controllers.InMemoryStorage
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.core.player.PlayerPhase
import tv.nomercy.player.core.player.PlayerState
import tv.nomercy.player.video.NMVideoPlayer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RestPlaybackBarTest {
	// start/inline
	@Test
	fun startingPlaybackKeepsTheMovieInline() =
		runTest {
			val player = NMVideoPlayer(RecordingVideoBackend(), scope = backgroundScope, storage = InMemoryStorage())
			player.setup()
			try {
				player.load(ChromeTestItem(title = "Film", url = "https://example.com/film.mp4"))
				player.play()
				val chrome = chromeStateOf(player, player.state(), null)
				assertTrue(chrome.playing)
				assertFalse(chrome.fullscreen)
			} finally {
				player.dispose()
			}
		}

	// seek/full-on-end
	@Test
	fun theBarFillsWhenTheLastFrameFallsShortOfTheDuration() {
		val player = NMVideoPlayer(RecordingVideoBackend())
		val last = PlayerState(time = 59.96, duration = 60.0, phase = PlayerPhase.ENDED, playState = PlayState.PAUSED)
		assertEquals(1f, chromeStateOf(player, last, null).progress)
	}

	// seek/jitter
	@Test
	fun theBarIgnoresClockJitterButFollowsAShortBackwardSeek() {
		val clock =
			object : RecordingVideoBackend() {
				var frame = 30.01

				override fun presentedTime(): Double = frame
			}
		val player = NMVideoPlayer(clock)
		val playing =
			PlayerState(time = clock.frame, duration = 60.0, playState = PlayState.PLAYING, phase = PlayerPhase.PLAYING)
		val before = chromeStateOf(player, playing, null).progress
		clock.frame = 29.99
		val jitter = chromeStateOf(player, playing.copy(time = clock.frame), null).progress
		val seeking = playing.copy(time = 29.5, phase = PlayerPhase.SEEKING)
		assertEquals((29.5 / 60).toFloat(), chromeStateOf(player, seeking, null).progress)
		assertEquals(0.5f, before)
		assertEquals(before, jitter)
	}
}
