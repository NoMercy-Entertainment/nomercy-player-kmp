// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package tv.nomercy.player.video.ass

import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import tv.nomercy.libass.AssSize
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.ItemChange
import tv.nomercy.player.core.events.SubtitlePayload
import tv.nomercy.player.core.events.SubtitlesPayload
import tv.nomercy.player.core.ports.FetchResponse
import tv.nomercy.player.core.ports.SubtitleTrack
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SubtitleFramesJvmTest {
	// subtitles/storage-size-per-track
	@Test
	fun switchingScriptResolutionChangesStorageInBothDirections() =
		runTest {
			val smaller = skeletonAss().replace("1920", "1280").replace("1080", "720")
			withDesktopCaptions(answer = { url ->
				if (url == SIGN_TRACK) FetchResponse(200, body = smaller) else episodeAsset(url)
			}) {
				val sizes = listOf(FULL_TRACK to AssSize(1920, 1080), SIGN_TRACK to AssSize(1280, 720))
				for ((track, size) in sizes + sizes.first()) {
					assertTrue(plugin.load(track, null))
					assertEquals(size, renderer.storageSize())
					assertTrue(hasInk())
				}
			}
		}

	// subtitles/late-or-early-start-without-cause
	@Test
	fun theFirstCueStartsOnItsTimestampEvenAfterReturningToTheEpisode() =
		runTest {
			val other = skeletonAss().replace("0:00:01.00", "0:00:03.00")
			withDesktopCaptions(answer = { url ->
				if (url == SIGN_TRACK) FetchResponse(200, body = other) else episodeAsset(url)
			}) {
				val startsAt = 1_000L
				val episodes = listOf(FULL_TRACK, SIGN_TRACK)
				for (index in listOf(0, 1, 0)) {
					val url = episodes[index]
					val track = SubtitleTrack("captions", "en", "Full", format = "ass", url = url)
					player.emit(CoreEvents.Item, ItemChange(item = null, index = index))
					player.emit(CoreEvents.Subtitles, SubtitlesPayload(tracks = listOf(track)))
					player.emit(CoreEvents.Subtitle, SubtitlePayload(track = 0.0))
					player.emit(CoreEvents.MediaReady, Unit)
					runCurrent()
					assertEquals(url, plugin.subtitle())
					assertFalse(hasInk(startsAt - 1))
					assertEquals(index == 0, hasInk(startsAt))
					assertTrue(hasInk(3_000L))
				}
			}
		}
}
