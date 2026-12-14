// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.subtitles

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.SubtitleCueChange
import tv.nomercy.player.core.events.TimeUpdate
import tv.nomercy.player.core.media.PlaylistItem
import tv.nomercy.player.core.ports.SubtitleTrack
import tv.nomercy.player.testing.FakeFetcher
import tv.nomercy.player.testing.FakeVideoBackend
import tv.nomercy.player.video.NMVideoPlayer
import tv.nomercy.player.video.item.VideoPlaylistItem
import tv.nomercy.player.video.item.WatchProgress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

// Port of web media-tracks-descriptions.test.ts (player-web 6f3ae03d).
class DescriptionTrackTest {
    private class Film(
        override val subtitles: List<SubtitleTrack>,
        override val id: String = "sintel",
        override val url: String = "https://films.test/sintel.m3u8",
        override val title: String? = "Sintel",
        override val durationSeconds: Double? = 888.0,
        override val progress: WatchProgress? = null,
    ) : VideoPlaylistItem

    private fun TestScope.playerWith(fetcher: FakeFetcher): NMVideoPlayer {
        val backend = FakeVideoBackend()
        return NMVideoPlayer(backend, backend, scope = backgroundScope, fetcher = fetcher)
    }

    private fun tick(
        player: NMVideoPlayer,
        seconds: Double,
    ) {
        player.emit(CoreEvents.Time, TimeUpdate(time = seconds, duration = 888.0, percentage = 0.0))
    }

    private suspend fun NMVideoPlayer.queueFilm() {
        setup()
        queue(listOf<PlaylistItem>(Film(subtitles = listOf(SUBTITLE, DESCRIPTION))))
    }

    @Test
    fun descriptionTracksStayOutOfSubtitlesAndListInDescriptionTracks() =
        runTest {
            val player = playerWith(FakeFetcher())
            player.queueFilm()

            assertEquals(listOf(SUBTITLE.id), player.subtitles().map { it.id })
            assertEquals(listOf(DESCRIPTION.id), player.descriptionTracks().map { it.id })
            assertEquals("descriptions", player.descriptionTracks().single().kind)
        }

    @Test
    fun subtitleAndDescriptionCuesArriveTogetherOnSeparateEvents() =
        runTest {
            val fetcher =
                FakeFetcher()
                    .respondWith(
                        body = vtt("Hello"),
                    ).respondWith(body = vtt("A man opens the door."))
            val player = playerWith(fetcher)
            player.queueFilm()
            val subtitleCues: MutableList<SubtitleCueChange> = mutableListOf()
            val descriptionCues: MutableList<SubtitleCueChange> = mutableListOf()
            player.on(CoreEvents.SubtitleCue) { subtitleCues += it }
            player.on(CoreEvents.DescriptionCue) { descriptionCues += it }

            player.subtitle(SUBTITLE)
            yield()
            player.setDescriptionTrack(DESCRIPTION.id)
            yield()
            tick(player, 1.0)

            assertEquals(listOf("Hello"), subtitleCues.last().cues.map { it.plainText })
            assertEquals(listOf("A man opens the door."), descriptionCues.last().cues.map { it.plainText })
            assertEquals(DESCRIPTION.id, player.descriptionTrack()?.id)
        }

    @Test
    fun subtitlesOffLeavesTheDescriptionStreamAndNullStopsIt() =
        runTest {
            val fetcher = FakeFetcher().respondWith(body = vtt("A man opens the door."))
            val player = playerWith(fetcher)
            player.queueFilm()
            val descriptionCues: MutableList<SubtitleCueChange> = mutableListOf()
            player.on(CoreEvents.DescriptionCue) { descriptionCues += it }

            player.setDescriptionTrack(DESCRIPTION.id)
            yield()
            player.subtitle(null)
            tick(player, 1.0)

            assertEquals(1, descriptionCues.last().cues.size)

            player.setDescriptionTrack(null)

            assertTrue(descriptionCues.last().cues.isEmpty())
            assertNull(player.descriptionTrack())
        }

    @Test
    fun anUnknownIdIsANoOp() =
        runTest {
            val player = playerWith(FakeFetcher())
            player.queueFilm()

            player.setDescriptionTrack("nope")

            assertNull(player.descriptionTrack())
        }

    private companion object {
        fun vtt(text: String): String = "WEBVTT\n\n00:00:00.000 --> 00:00:05.000\n$text\n"

        val SUBTITLE =
            SubtitleTrack(
                id = "sub-en",
                language = "en",
                label = "English",
                url = "https://films.test/en.vtt",
            )

        val DESCRIPTION =
            SubtitleTrack(
                id = "desc-en",
                language = "en",
                label = "English descriptions",
                kind = "descriptions",
                url = "https://films.test/desc-en.vtt",
            )
    }
}
