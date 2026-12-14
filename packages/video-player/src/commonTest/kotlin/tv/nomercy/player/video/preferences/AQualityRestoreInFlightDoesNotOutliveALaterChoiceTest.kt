// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.preferences

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import tv.nomercy.player.core.controllers.InMemoryStorage
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.ports.QualityLevel
import tv.nomercy.player.core.ports.Storage
import tv.nomercy.player.testing.FakeVideoBackend
import tv.nomercy.player.video.NMVideoPlayer
import tv.nomercy.player.video.VideoItem
import kotlin.test.Test
import kotlin.test.assertNull

/**
 * A restore that read the old pin before the viewer went back to Auto must not
 * apply it afterwards. Flaky once in a loaded gate (issue 16): the writes were
 * separate coroutines, so awaitWrites() waited only for the last one.
 */
class AQualityRestoreInFlightDoesNotOutliveALaterChoiceTest {
    // Holds the first read that finds a pin, after it has read, like a slow disk.
    private class SlowPinRead(
        private val inner: InMemoryStorage,
        val gate: CompletableDeferred<Unit>,
    ) : Storage {
        private var held: Boolean = false

        override suspend fun get(key: String): String? {
            val value: String? = inner.get(key)
            if (!held && value?.contains("\"auto\":false") == true) {
                held = true
                gate.await()
            }
            return value
        }

        override suspend fun set(
            key: String,
            value: String,
        ) = inner.set(key, value)

        override suspend fun remove(key: String) = inner.remove(key)
    }

    @Test
    fun aRestoreThatReadThePinBeforeAutoDoesNotApplyItAfterwards() =
        runTest {
            val gate = CompletableDeferred<Unit>()
            val backend = FakeVideoBackend()
            val player =
                NMVideoPlayer(backend = backend, video = backend, storage = SlowPinRead(InMemoryStorage(), gate))
            player.setup(PlayerConfig())
            player.queue(listOf(VideoItem(id = "a", url = "https://media.example.test/a.m3u8", title = "A")))
            backend.levels = listOf(fullHd, hd)
            val plugin = VideoPreferencesPlugin(player, VideoPreferencesOptions())
            player.addPlugin(plugin)

            player.quality(fullHd)
            plugin.awaitWrites()
            player.emit(CoreEvents.MediaReady, Unit)
            player.quality(null)

            withContext(Dispatchers.Default) {
                launch {
                    delay(SLOW_READ_MS)
                    gate.complete(Unit)
                }
                plugin.awaitWrites()
                backend.quality(fullHd)
                plugin.restore()
                delay(SLOW_READ_MS * 2)
            }

            assertNull(player.quality(), "the restore that read the pin applied it after the viewer chose Auto")
        }
}

private const val SLOW_READ_MS = 200L

private val fullHd = QualityLevel(height = 1080, bitrate = 6_000_000, codec = "avc1")
private val hd = QualityLevel(height = 720, bitrate = 2_500_000, codec = "avc1")
