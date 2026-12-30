// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package tv.nomercy.player.video.ass

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.SubtitlePayload
import tv.nomercy.player.core.events.SubtitlesPayload
import tv.nomercy.player.core.ports.FetchResponse
import tv.nomercy.player.core.ports.SubtitleTrack
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class SubtitleTracksJvmTest {
	private val full = SubtitleTrack("full", "en", "Full", format = "ass", url = FULL_TRACK)
	private val signs = full.copy(id = "sign", label = "Signs", url = SIGN_TRACK)

	// subtitles/first-enable-loads-overlay
	@Test
	fun theAlreadySelectedTrackPaintsWhenTheFirstFontArrives() =
		runTest {
			val pending = CompletableDeferred<Unit>()
			withDesktopCaptions(full, answer = { url ->
				if (url == EPISODE_FACE) pending.await()
				episodeAsset(url)
			}) {
				val painted = mutableListOf<Boolean>()
				plugin.onFrameInvalidated = {
					if ("episode.ttf" in plugin.fonts()) painted += hasInk()
				}
				runCurrent()
				assertTrue(plugin.fonts().isEmpty())
				pending.complete(Unit)
				runCurrent()
				assertEquals(FULL_TRACK, plugin.subtitle())
				assertTrue(painted.any { it }, "The first frame with the episode font was blank")
			}
		}

	// subtitles/old-render-loop-stops
	@Test
	fun switchingClearsOldMasksAndCancelsThePendingTrackOnTheSameRenderer() =
		runTest {
			val pending = CompletableDeferred<Unit>()
			var canceled = false
			withDesktopCaptions(answer = { url ->
				if (url == SIGN_TRACK) {
					try {
						pending.await()
					} finally {
						canceled = !pending.isCompleted
					}
					FetchResponse(200, body = skeletonAss())
				} else {
					episodeAsset(url)
				}
			}) {
				player.emit(CoreEvents.Subtitles, SubtitlesPayload(tracks = listOf(full, signs)))
				player.emit(CoreEvents.Subtitle, SubtitlePayload(track = 0.0))
				runCurrent()
				assertTrue(hasInk())
				player.emit(CoreEvents.Subtitle, SubtitlePayload(track = 1.0))
				runCurrent()
				assertFalse(hasInk())
				player.emit(CoreEvents.Subtitle, SubtitlePayload(track = 0.0))
				runCurrent()
				assertTrue(canceled)
				pending.complete(Unit)
				runCurrent()
				assertSame(renderer, plugin.renderer())
				assertEquals(FULL_TRACK, plugin.subtitle())
				assertTrue(hasInk())
			}
		}
}
