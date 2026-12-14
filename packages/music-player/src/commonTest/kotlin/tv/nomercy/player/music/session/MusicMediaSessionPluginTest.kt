// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.music.session

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.controllers.ComposedPlayer
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.ItemChange
import tv.nomercy.player.core.media.PlaylistItem
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.plugin.PlayerTransportCommands
import tv.nomercy.player.core.plugin.TransportCommands
import tv.nomercy.player.core.ports.NowPlaying
import tv.nomercy.player.core.ports.SystemTransport
import tv.nomercy.player.core.ports.TransportActions
import tv.nomercy.player.core.ports.TransportPlaybackState
import tv.nomercy.player.music.NMMusicPlayer
import tv.nomercy.player.music.SilentBackend
import tv.nomercy.player.music.TwoTrackBackend
import tv.nomercy.player.music.connect.FakeMusicConnectChannel
import tv.nomercy.player.music.connect.MusicConnectPlugin
import tv.nomercy.player.music.connect.MusicPlayerState
import tv.nomercy.player.music.item.MusicPlaylistItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

private data class Track(
    override val id: String = "t1",
    override val url: String = "https://media.example.test/wish-you-were-here.flac",
    override val title: String? = null,
    override val name: String = "Wish You Were Here",
    override val artist: String? = null,
    override val album: String? = null,
    override val image: String? = null,
    override val cover: String? = null,
) : MusicPlaylistItem

private class CapturingTransport : SystemTransport {
    var lastNowPlaying: NowPlaying? = null
        private set

    override fun setNowPlaying(nowPlaying: NowPlaying) {
        lastNowPlaying = nowPlaying
    }

    override fun setPlaybackState(
        state: TransportPlaybackState,
        positionMs: Long,
        playbackRate: Double,
    ) = Unit

    override fun setActionHandlers(actions: TransportActions) = Unit

    override fun clear() = Unit

    override fun release() = Unit
}

private class SilentCommands : TransportCommands {
    override fun play() = Unit

    override fun pause() = Unit

    override fun stop() = Unit

    override fun seekTo(positionMs: Long) = Unit
}

// A platform can deliver its last pause/stop callbacks while tearing down a
// session. A real button uses the same handlers before release.
private class ReleaseCallbacksTransport : SystemTransport by CapturingTransport() {
    private var handlers: TransportActions? = null
    var stale: Boolean = false

    override val isReleased: Boolean get() = stale

    override fun setActionHandlers(actions: TransportActions) {
        handlers = actions
    }

    fun pressStop() {
        handlers?.onStop?.invoke()
    }

    override fun release() {
        handlers?.onPause?.invoke()
        handlers?.onStop?.invoke()
    }
}

// The four things a music notification draws.
//
// Without the mapping this proves, a track reaches the lock screen as a file
// name in a grey box: NowPlaying carries an artist, an album and a cover, and
// nothing in this library was filling any of them.
class MusicMediaSessionPluginTest {
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun TestScope.eager(): CoroutineScope = CoroutineScope(UnconfinedTestDispatcher(testScheduler))

    private suspend fun TestScope.passiveSession():
        Triple<MusicMediaSessionPlugin, ReleaseCallbacksTransport, FakeMusicConnectChannel> {
        val backend = TwoTrackBackend()
        val channel = FakeMusicConnectChannel(deviceId = "dev-a")
        val player = NMMusicPlayer(backend, backend)
        val scope = eager()
        val transport = ReleaseCallbacksTransport()
        val session = MusicMediaSessionPlugin(PlayerTransportCommands(player, scope)) { transport }

        player.setup()
        player.addPlugin(MusicConnectPlugin(player, channel, scope))
        player.addPlugin(session)
        testScheduler.runCurrent()
        channel.broadcast(MusicPlayerState(deviceId = "dev-b", seq = 1, item = Track()))
        testScheduler.runCurrent()
        channel.sent.clear()
        return Triple(session, transport, channel)
    }

    @Test
    fun releasingAPassiveMediaSessionDoesNotCommandTheActiveDevice() =
        runTest {
            val (session, _, channel) = passiveSession()

            session.dispose()
            testScheduler.runCurrent()

            assertEquals(emptyList(), channel.sent, "session teardown forwarded pause or stop to the active device")
        }

    @Test
    fun notificationStopStillReachesTheServerWhilePassive() =
        runTest {
            val (_, transport, channel) = passiveSession()

            transport.pressStop()
            testScheduler.runCurrent()

            assertEquals(listOf("stop"), channel.sent)
        }

    @Test
    fun aReplacedMediaSessionDoesNotForwardItsOldStopHandler() =
        runTest {
            val (_, transport, channel) = passiveSession()

            transport.stale = true
            transport.pressStop()
            testScheduler.runCurrent()

            assertEquals(emptyList(), channel.sent)
        }

    private suspend fun announce(item: PlaylistItem): NowPlaying? {
        val transport = CapturingTransport()
        val player = ComposedPlayer(backend = null)
        player.setup(PlayerConfig())
        player.addPlugin(MusicMediaSessionPlugin(SilentCommands()) { transport })

        player.emit(CoreEvents.Item, ItemChange(item = item, index = 0))
        return transport.lastNowPlaying
    }

    @Test
    fun aTrackReachesTheLockScreenAsNameArtistAlbumAndCover() =
        runTest {
            val playing: NowPlaying? =
                announce(
                    Track(
                        artist = "Pink Floyd",
                        album = "Wish You Were Here",
                        image = "https://images.example.test/wywh.jpg",
                    ),
                )

            assertEquals("Wish You Were Here", playing?.title)
            assertEquals("Pink Floyd", playing?.artist)
            assertEquals("Wish You Were Here", playing?.album)
            assertEquals("https://images.example.test/wywh.jpg", playing?.artworkUrl)
        }

    @Test
    fun theTitleIsTheTrackNameRatherThanTheGenericItemTitle() =
        runTest {
            // Core reads title; music items carry both, and the name is the one a
            // listener recognises. A host that fills only title still has core's
            // fallback, and one that fills both must not get the wrong of the two.
            assertEquals("Wish You Were Here", announce(Track(title = "track-04"))?.title)
        }

    @Test
    fun theOlderCoverFieldIsReadWhenTheCanonicalImageIsAbsent() =
        runTest {
            assertEquals("cover.jpg", announce(Track(cover = "cover.jpg"))?.artworkUrl)
            assertEquals("image.jpg", announce(Track(image = "image.jpg", cover = "cover.jpg"))?.artworkUrl)
        }

    @Test
    fun aTrackWithNoArtistOrAlbumLeavesThoseLinesOutRatherThanBlank() =
        runTest {
            val playing: NowPlaying? = announce(Track())

            assertNull(playing?.artist)
            assertNull(playing?.album)
            assertNull(playing?.artworkUrl)
        }

    // Reproduces the exact call pattern MusicPlayerFacade.playTrack makes:
    // queue(listOf(item)) then item(id, autoplay = true) — a fresh single-item
    // queue on every tap, not queue-then-move-cursor within a stable list. A
    // real device (Samsung SM-A137F, 2026-09-07) showed a second track playing
    // — correct art, correct title in the app's own UI — while
    // dumpsys media_session still reported the FIRST track's metadata,
    // unchanged, minutes later: Android Auto and the lock screen both read
    // that stale platform session, not the app's UI state.
    @Test
    fun aSecondTrackPlayedTheSameWayTheAppPlaysOneUpdatesTheSession() =
        runTest {
            val transport = CapturingTransport()
            val backend = SilentBackend()
            val player = NMMusicPlayer(backend)
            player.setup()
            player.addPlugin(MusicMediaSessionPlugin(SilentCommands()) { transport })

            val first = Track(id = "kogong", name = "Kogong", artist = "Mark Forster")
            player.queue(listOf(first))
            player.item(first.id, autoplay = true)
            assertEquals("Kogong", transport.lastNowPlaying?.title, "the first track never reached the session")

            val second = Track(id = "strip-my-mind", name = "Strip My Mind", artist = "Red Hot Chili Peppers")
            player.queue(listOf(second))
            player.item(second.id, autoplay = true)

            assertEquals(
                "Strip My Mind",
                transport.lastNowPlaying?.title,
                "the session kept showing the first track after a second one started playing",
            )
        }
}
