// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.preferences

import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.controllers.InMemoryStorage
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.ports.Storage
import tv.nomercy.player.core.ports.SubtitleTrack
import tv.nomercy.player.testing.FakeVideoBackend
import tv.nomercy.player.video.NMVideoPlayer
import tv.nomercy.player.video.item.VideoPlaylistItem
import tv.nomercy.player.video.item.WatchProgress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A restore that read the outgoing item's list never applies it to the next
 * item. The list switch lands between the read and the apply, which is the
 * order that announced index -1 and left the captions dark.
 */
class StaleSubtitleRestoreIsDroppedTest {
    // Runs a hook on the first read, standing in for the item change that
    // lands while a restore is waiting on the store.
    private class HookedStorage(
        private val inner: InMemoryStorage,
    ) : Storage {
        var onFirstGet: (suspend () -> Unit)? = null

        override suspend fun get(key: String): String? {
            val pending = onFirstGet?.takeIf { key.endsWith("subtitle") }
            pending?.let { hook ->
                onFirstGet = null
                hook()
            }
            return inner.get(key)
        }

        override suspend fun set(
            key: String,
            value: String,
        ) = inner.set(key, value)

        override suspend fun remove(key: String) = inner.remove(key)
    }

    @Test
    fun aRestoreThatStartedOnTheOutgoingItemAnnouncesNoMissingTrack() =
        runTest {
            val inner = InMemoryStorage()
            val first = player(inner)
            first.player.item("a")
            first.player.subtitle(first.player.subtitles().first { it.format == "ass" })
            first.prefs.awaitWrites()

            // A fresh player has no selection yet, so the restore finds the saved
            // pick missing from the player, reads the outgoing list, and only then
            // waits on the store.
            val storage = HookedStorage(inner)
            val second = player(storage)
            second.player.item("a")
            val announced = mutableListOf<Double>()
            second.player.on(CoreEvents.Subtitle) { payload -> payload.track?.let { announced += it } }
            storage.onFirstGet = { second.player.item("b") }
            second.prefs.restore()
            second.prefs.awaitWrites()

            assertTrue(announced.none { it < 0.0 }, "a track of the outgoing item was announced as index $announced")

            // Dropping the stale pick must leave the want owed, and the item now loaded
            // gets its own styled track once it is ready: never dark with nothing owed.
            second.player.emit(CoreEvents.MediaReady, Unit)
            second.prefs.awaitWrites()
            assertEquals("b-ass", second.player.subtitle()?.id, "the loaded item was left without its styled track")
        }

    private class Rig(
        val player: NMVideoPlayer,
        val prefs: VideoPreferencesPlugin,
    )

    private suspend fun player(storage: Storage): Rig {
        val backend = FakeVideoBackend()
        val player = NMVideoPlayer(backend = backend, video = backend, storage = storage)
        player.setup(PlayerConfig())
        player.queue(listOf(episode("a"), episode("b")))
        val prefs = VideoPreferencesPlugin(player, VideoPreferencesOptions())
        player.addPlugin(prefs)
        return Rig(player, prefs)
    }

    private fun episode(id: String): VideoPlaylistItem =
        object : VideoPlaylistItem {
            override val id: String = id
            override val url: String = "https://media.example.test/$id.m3u8"
            override val title: String? = null
            override val durationSeconds: Double? = null
            override val progress: WatchProgress? = null
            override val subtitles: List<SubtitleTrack> =
                listOf(
                    SubtitleTrack(
                        id = "$id-vtt",
                        language = "eng",
                        label = "English",
                        format = "vtt",
                        url = "https://media.example.test/$id/en.vtt",
                    ),
                    SubtitleTrack(
                        id = "$id-ass",
                        language = "eng",
                        label = "English (Full)",
                        format = "ass",
                        url = "https://media.example.test/$id/full.ass",
                    ),
                )
        }
}
