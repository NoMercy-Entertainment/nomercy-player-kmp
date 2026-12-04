// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.plugins.cast

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import tv.nomercy.player.core.plugin.fakes.FakePluginHost
import tv.nomercy.player.core.plugin.LifecycleRegistry
import tv.nomercy.player.core.plugins.session.MediaImage
import tv.nomercy.player.core.plugins.session.MediaSessionEventKeys
import tv.nomercy.player.core.plugins.session.MediaSessionMetadata
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The cast sender, driven without a television in the room.
 *
 * Which is the point of [CastSession] being a port: the disconnect-and-resume
 * path is the one that decides whether a viewer whose receiver drops off the
 * network keeps watching or stares at a stopped player, and it is unreachable
 * from a test that needs real hardware.
 */
class CastSenderPluginTest {

    private class FakeSession : CastSession {
        var connected: Boolean = false
        var loaded: CastMediaInfo? = null
        var loadedAt: Double = 0.0
        var loads: Int = 0
        val commands: MutableList<String> = mutableListOf()
        val nowPlayingUpdates: MutableList<Pair<String, CastMediaMetadata>> = mutableListOf()
        var updateFailure: Throwable? = null
        private var listener: ((CastSenderEvents) -> Unit)? = null

        override fun isConnected(): Boolean = connected
        override fun deviceName(): String? = "Living room"
        override suspend fun connect() { connected = true }
        override suspend fun disconnect() { connected = false }

        override suspend fun load(media: CastMediaInfo, positionSeconds: Double) {
            loaded = media
            loadedAt = positionSeconds
            loads += 1
        }

        override suspend fun updateNowPlaying(contentId: String, metadata: CastMediaMetadata) {
            updateFailure?.let { throw it }
            nowPlayingUpdates += contentId to metadata
        }

        override suspend fun play() { commands += "play" }
        override suspend fun pause() { commands += "pause" }
        override suspend fun stop() { commands += "stop" }
        override suspend fun seekTo(positionSeconds: Double) { commands += "seek:$positionSeconds" }
        override suspend fun setVolume(level: Double) { commands += "volume:$level" }
        override suspend fun setMuted(muted: Boolean) { commands += "muted:$muted" }

        override fun observe(listener: (CastSenderEvents) -> Unit): () -> Unit {
            this.listener = listener
            return { this.listener = null }
        }

        fun report(event: CastSenderEvents) { listener?.invoke(event) }
    }

    private class RecordingTransport : tv.nomercy.player.core.plugin.TransportCommands {
        val calls: MutableList<String> = mutableListOf()
        override fun play() { calls += "play" }
        override fun pause() { calls += "pause" }
        override fun stop() { calls += "stop" }
        override fun seekTo(positionMs: Long) { calls += "seek:$positionMs" }
    }

    private class RecordingVolume : tv.nomercy.player.core.plugin.VolumeCommands {
        val calls: MutableList<String> = mutableListOf()
        override fun volume(level: Int) { calls += "volume:$level" }
        override fun mute() { calls += "mute" }
        override fun unmute() { calls += "unmute" }
    }

    // Registered the way the player registers one: a plugin reaching for its
    // logger before initialize() throws, which is the whole point of that guard.
    private fun TestScope.plugin(
        session: CastSession?,
        transport: RecordingTransport = RecordingTransport(),
        volume: RecordingVolume = RecordingVolume(),
        opts: CastSenderOptions = CastSenderOptions(),
    ): CastSenderPlugin = CastSenderPlugin(transport, volume, session, opts).also { built ->
        // backgroundScope, because a LifecycleRegistry holds a supervisor job
        // that outlives the body — on the test's own scope runTest waits a
        // minute for it and then fails every case with a timeout.
        built.initialize(FakePluginHost(), opts, LifecycleRegistry(backgroundScope))
    }

    private val item = CastMediaInfo(contentId = "ep-1", contentType = "")

    // While nothing is connected the commands are the local player's. A plugin
    // that forwarded to a receiver that is not there is a pause button that
    // pauses nothing.
    @Test
    fun commandsGoToTheLocalPlayerWhileNothingIsConnected() = runTest {
        val transport = RecordingTransport()
        val volume = RecordingVolume()
        val sender = plugin(FakeSession(), transport, volume)

        sender.play()
        sender.seekTo(positionSeconds = 30.0)
        sender.setVolume(40)

        assertEquals(listOf("play", "seek:30000"), transport.calls)
        assertEquals(listOf("volume:40"), volume.calls)
    }

    @Test
    fun commandsGoToTheReceiverOnceItIsConnected() = runTest {
        val session = FakeSession()
        val transport = RecordingTransport()
        val sender = plugin(session, transport)
        sender.use()

        session.report(CastSenderEvents.Connected("Living room"))
        sender.play()
        sender.setVolume(50)

        assertTrue(sender.isConnected())
        assertEquals(listOf("play", "volume:0.5"), session.commands)
        // Only the pause at connect, which keeps the local player silent.
        assertEquals(listOf("pause"), transport.calls, "the local player was told as well")
    }

    /**
     * The whole reason the receiver's position is kept.
     *
     * The local player has been paused since the session started, so its own
     * clock reads whatever the film was at when casting began — usually an hour
     * wrong. Resuming has to seek to where the RECEIVER was.
     */
    @Test
    fun disconnectingResumesLocallyAtTheReceiversPosition() = runTest {
        val session = FakeSession()
        val transport = RecordingTransport()
        val sender = plugin(session, transport, opts = CastSenderOptions(resumeLocalOnDisconnect = true))
        sender.use()

        session.report(CastSenderEvents.Connected("Living room"))
        session.report(CastSenderEvents.RemoteState(1284.0, CastPlaybackState.PLAYING))
        session.report(CastSenderEvents.Disconnected)

        assertFalse(sender.isConnected())
        assertEquals(listOf("pause", "seek:1284000", "play"), transport.calls)
    }

    // Web core 2.10.1 resumes locally by default; the two references agree.
    @Test
    fun disconnectingResumesLocallyByDefault() = runTest {
        val session = FakeSession()
        val transport = RecordingTransport()
        val sender = plugin(session, transport)
        sender.use()

        session.report(CastSenderEvents.Connected("Living room"))
        session.report(CastSenderEvents.RemoteState(300.0, CastPlaybackState.PLAYING))
        session.report(CastSenderEvents.Disconnected)

        assertTrue(CastSenderOptions().resumeLocalOnDisconnect)
        assertEquals(listOf("pause", "seek:300000", "play"), transport.calls)
    }

    @Test
    fun disconnectWithoutReceiverStateKeepsTheLocalPosition() = runTest {
        val session = FakeSession()
        val transport = RecordingTransport()
        val sender = plugin(session, transport, opts = CastSenderOptions(resumeLocalOnDisconnect = true))
        sender.use()

        session.report(CastSenderEvents.Connected("Living room"))
        session.report(CastSenderEvents.Disconnected)

        assertEquals(listOf("pause", "play"), transport.calls)
        assertEquals(0.0, sender.remotePosition())
    }

    @Test
    fun secondSessionCannotReuseThePreviousReceiverPosition() = runTest {
        val session = FakeSession()
        val transport = RecordingTransport()
        val sender = plugin(session, transport, opts = CastSenderOptions(resumeLocalOnDisconnect = true))
        sender.use()

        session.report(CastSenderEvents.Connected("Living room"))
        session.report(CastSenderEvents.RemoteState(1284.0, CastPlaybackState.PLAYING))
        session.report(CastSenderEvents.Disconnected)
        transport.calls.clear()
        session.report(CastSenderEvents.Connected("Living room"))
        session.report(CastSenderEvents.Disconnected)

        assertEquals(listOf("pause", "play"), transport.calls)
        assertEquals(0.0, sender.remotePosition())
    }

    @Test
    fun disconnectingLeavesPlaybackAloneWhenResumingIsTurnedOff() = runTest {
        val session = FakeSession()
        val transport = RecordingTransport()
        val sender = plugin(session, transport, opts = CastSenderOptions(resumeLocalOnDisconnect = false))
        sender.use()

        session.report(CastSenderEvents.Connected("Living room"))
        session.report(CastSenderEvents.RemoteState(600.0, CastPlaybackState.PLAYING))
        session.report(CastSenderEvents.Disconnected)

        assertEquals(listOf("pause"), transport.calls, "playback was resumed unasked")
    }

    /**
     * A receiver told to load what it is already playing starts it again from
     * the beginning, which a viewer sees as the film jumping to the top.
     */
    @Test
    fun castingTheSameItemTwiceDoesNotReloadTheReceiver() = runTest {
        val session = FakeSession()
        val sender = plugin(session)
        sender.use()

        sender.cast(item, positionSeconds = 12.0)
        sender.cast(item, positionSeconds = 400.0)

        assertEquals(1, session.loads)
        assertEquals(12.0, session.loadedAt)
    }

    // An item that names no content type would reach the receiver as a stream
    // it does not recognise, and the failure arrives as a blank television.
    @Test
    fun anItemWithNoContentTypeGetsTheConfiguredDefault() = runTest {
        val session = FakeSession()
        val sender = plugin(session, opts = CastSenderOptions(defaultContentType = "video/webm"))
        sender.use()

        sender.cast(item, positionSeconds = 0.0)

        assertEquals("video/webm", session.loaded?.contentType)
        assertEquals(CastStreamType.BUFFERED, session.loaded?.streamType)
    }

    @Test
    fun aLiveItemIsSentAsALiveStream() = runTest {
        val session = FakeSession()
        val sender = plugin(session, opts = CastSenderOptions(live = true))
        sender.use()

        sender.cast(item, positionSeconds = 0.0)

        assertEquals(CastStreamType.LIVE, session.loaded?.streamType)
    }

    // The web's cast:availability: a chrome shows the cast button only while a device can be reached.
    @Test
    fun availabilityIsAnnouncedOncePerChange() = runTest {
        val session = FakeSession()
        val host = FakePluginHost()
        val sender = CastSenderPlugin(RecordingTransport(), RecordingVolume(), session)
        sender.initialize(host, CastSenderOptions(), LifecycleRegistry(backgroundScope))
        sender.use()

        session.report(CastSenderEvents.Availability(true))
        session.report(CastSenderEvents.Availability(true))
        val whileReachable = sender.isAvailable()
        session.report(CastSenderEvents.Availability(false))

        assertTrue(whileReachable)
        assertFalse(sender.isAvailable())
        assertEquals(
            listOf(CastSenderEvents.Availability(true), CastSenderEvents.Availability(false)),
            host.emitted.filter { it.first.endsWith(":cast:availability") }.map { it.second },
        )
    }

    @Test
    fun theConnectedDeviceNameIsKeptForTheSession() = runTest {
        val session = FakeSession()
        val sender = plugin(session)
        sender.use()

        val before = sender.deviceName()
        session.report(CastSenderEvents.Connected("Bedroom TV"))
        val during = sender.deviceName()
        session.report(CastSenderEvents.Disconnected)

        assertEquals(null, before)
        assertEquals("Bedroom TV", during)
        assertEquals(null, sender.deviceName())
    }

    // The receiver is the only output: the local player goes silent at connect.
    @Test
    fun connectingPausesTheLocalPlayer() = runTest {
        val session = FakeSession()
        val transport = RecordingTransport()
        val sender = plugin(session, transport)
        sender.use()

        session.report(CastSenderEvents.Connected("Living room"))

        assertEquals(listOf("pause"), transport.calls)
    }

    // Stop casting on a paused receiver: the viewer gets the film back paused, not playing.
    @Test
    fun handingBackFromAPausedReceiverStaysPaused() = runTest {
        val session = FakeSession()
        val transport = RecordingTransport()
        val sender = plugin(session, transport, opts = CastSenderOptions(resumeLocalOnDisconnect = true))
        sender.use()

        session.report(CastSenderEvents.Connected("Living room"))
        session.report(CastSenderEvents.RemoteState(300.0, CastPlaybackState.PLAYING))
        session.report(CastSenderEvents.RemoteState(312.0, CastPlaybackState.PAUSED))
        session.report(CastSenderEvents.Disconnected)

        assertEquals(listOf("pause", "seek:312000", "pause"), transport.calls)
    }

    // The routing hand-off is launched; an eager dispatcher runs it inside report().
    private fun TestScope.eager(): CoroutineScope = CoroutineScope(UnconfinedTestDispatcher(testScheduler))

    private class RoutingSender(
        transport: RecordingTransport,
        session: CastSession,
        opts: CastSenderOptions,
    ) : CastSenderPlugin(transport, RecordingVolume(), session, opts) {
        var remote: CastRemoteSession? = null
        val changes: MutableList<CastRemoteChange> = mutableListOf()
        val detached: MutableList<Boolean> = mutableListOf()

        override fun routesPlayback(): Boolean = true

        override suspend fun attachRemote(remote: CastRemoteSession) {
            this.remote = remote
            remote.onChange { changes += it }
        }

        override fun detachRemote(resume: Boolean) {
            detached += resume
        }

        override fun currentMediaInfo(): CastMediaInfo = CastMediaInfo(contentId = "ep-1", contentType = "")
    }

    // A routing subclass takes playback over; the base leaves the local player to it.
    @Test
    fun aRoutingSubclassGetsTheReceiverAndTheBaseLeavesTheLocalPlayerAlone() = runTest {
        val session = FakeSession()
        val transport = RecordingTransport()
        val opts = CastSenderOptions(resumeLocalOnDisconnect = true)
        val sender = RoutingSender(transport, session, opts)
        sender.initialize(FakePluginHost(), opts, LifecycleRegistry(eager()))
        sender.use()

        session.report(CastSenderEvents.Connected("Living room"))
        val remote = checkNotNull(sender.remote) { "attachRemote was not called" }
        session.report(CastSenderEvents.RemoteState(42.0, CastPlaybackState.PLAYING))
        session.report(CastSenderEvents.RemoteState(43.0, CastPlaybackState.PAUSED))
        session.report(CastSenderEvents.RemoteState(43.0, CastPlaybackState.ENDED))
        val time = remote.currentTime()
        remote.seek(90.0)
        remote.play()
        session.report(CastSenderEvents.Disconnected)

        assertEquals(43.0, time)
        assertEquals(
            listOf(
                CastRemoteChange.TIME, CastRemoteChange.PAUSED, CastRemoteChange.TIME,
                CastRemoteChange.PAUSED, CastRemoteChange.ENDED,
            ),
            sender.changes,
        )
        assertEquals(listOf("seek:90.0", "play"), session.commands)
        assertEquals(listOf(true), sender.detached)
        assertTrue(transport.calls.isEmpty(), "the base drove the local player too: ${transport.calls}")
    }

    @Test
    fun theReceiverLoadsTheCurrentItemPausedWhenAskedTo() = runTest {
        val session = FakeSession()
        val opts = CastSenderOptions()
        val sender = RoutingSender(RecordingTransport(), session, opts)
        sender.initialize(FakePluginHost(), opts, LifecycleRegistry(eager()))
        sender.use()
        session.report(CastSenderEvents.Connected("Living room"))

        checkNotNull(sender.remote).loadCurrentItem(startTime = 15.0, autoplay = false)

        assertEquals("ep-1", session.loaded?.contentId)
        assertEquals(15.0, session.loadedAt)
        assertEquals(listOf("pause"), session.commands)
        assertTrue(checkNotNull(sender.remote).playsCurrentItem())
    }

    // Playback is never blocked by a casting scheme that could not run.
    @Test
    fun withNoSessionTheLocalPlayerStillTakesEveryCommand() = runTest {
        val transport = RecordingTransport()
        val sender = plugin(session = null, transport = transport)

        sender.play()
        sender.pause()

        assertFalse(sender.isConnected())
        assertEquals(listOf("play", "pause"), transport.calls)
    }

    private class OwnMediaSender(
        session: CastSession,
        opts: CastSenderOptions,
    ) : CastSenderPlugin(RecordingTransport(), RecordingVolume(), session, opts) {
        override fun currentMediaInfo(): CastMediaInfo = CastMediaInfo(contentId = "mix.mp3", contentType = "")

        fun map(meta: MediaSessionMetadata): CastMediaMetadata = nowPlayingMetadata(meta)
    }

    private val nextTrack = MediaSessionMetadata(
        title = "Next Title",
        artist = "Next Artist",
        album = "Mix",
        artwork = listOf(MediaImage(src = "https://example.test/next.jpg")),
    )

    private suspend fun TestScope.castingOwnMedia(session: FakeSession, host: FakePluginHost): OwnMediaSender {
        val opts = CastSenderOptions()
        val sender = OwnMediaSender(session, opts)
        sender.initialize(host, opts, LifecycleRegistry(eager()))
        sender.use()
        session.report(CastSenderEvents.Connected("Living room"))
        sender.cast(CastMediaInfo(contentId = "mix.mp3", contentType = ""), positionSeconds = 0.0)
        session.loads = 0
        return sender
    }

    @Test
    fun theCastItemFollowsTheNowPlayingMetadataWithoutAReload() = runTest {
        val session = FakeSession()
        val host = FakePluginHost()
        castingOwnMedia(session, host)

        host.bus.emit(MediaSessionEventKeys.MetadataOnPlayer, nextTrack)

        assertEquals(0, session.loads, "a reload leaves a gap on the receiver")
        assertEquals(1, session.nowPlayingUpdates.size)
        val (contentId, metadata) = session.nowPlayingUpdates.single()
        assertEquals("mix.mp3", contentId)
        assertEquals("Next Title", metadata.title)
        assertEquals("Next Artist", metadata.extras["subtitle"])
        assertEquals(listOf(mapOf("url" to "https://example.test/next.jpg")), metadata.extras["images"])
    }

    @Test
    fun nothingIsSentWhileNothingIsCast() = runTest {
        val session = FakeSession()
        val host = FakePluginHost()
        val opts = CastSenderOptions()
        OwnMediaSender(session, opts).also {
            it.initialize(host, opts, LifecycleRegistry(eager()))
            it.use()
        }

        host.bus.emit(MediaSessionEventKeys.MetadataOnPlayer, nextTrack)

        assertTrue(session.nowPlayingUpdates.isEmpty())
    }

    @Test
    fun nothingIsSentWhileTheSessionPlaysOtherMedia() = runTest {
        val session = FakeSession()
        val host = FakePluginHost()
        castingOwnMedia(session, host)
        session.report(CastSenderEvents.MediaChanged("someone-elses.mp3"))

        host.bus.emit(MediaSessionEventKeys.MetadataOnPlayer, nextTrack)

        assertTrue(session.nowPlayingUpdates.isEmpty())
    }

    @Test
    fun aFailedUpdateGoesToTheCastErrorEvent() = runTest {
        val session = FakeSession().apply { updateFailure = IllegalStateException("receiver refused") }
        val host = FakePluginHost()
        castingOwnMedia(session, host)

        host.bus.emit(MediaSessionEventKeys.MetadataOnPlayer, nextTrack)

        val failed = host.emitted.filter { it.first == "plugin:cast-sender:cast:error" }.map { it.second }
        assertEquals(1, failed.size)
        assertEquals("receiver refused", (failed.single() as CastSenderEvents.Failed).error.message)
    }

    @Test
    fun theDefaultMappingIsGenericTitleSubtitleAndImages() = runTest {
        val mapped = OwnMediaSender(FakeSession(), CastSenderOptions()).map(nextTrack)

        assertEquals("Next Title", mapped.title)
        assertEquals("Next Artist", mapped.extras["subtitle"])
    }
}
