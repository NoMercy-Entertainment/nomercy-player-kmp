// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.cast

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import tv.nomercy.player.core.plugins.cast.CastRemoteChange
import tv.nomercy.player.core.plugins.cast.CastRemoteSession
import tv.nomercy.player.core.ports.BackendState
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.core.ports.LoadOptions
import tv.nomercy.player.core.ports.VideoBackend

/**
 * The local video backend with the receiver in front of it. While casting the
 * local video is paused and silent, and play, pause, seek, time and state go to
 * the receiver; tracks and levels stay the local ones. The port of the web video
 * player's `CastBackend`, and the twin of the music player's.
 */
internal class CastBackend(
    private val inner: VideoBackend,
    private val scope: CoroutineScope,
) : VideoBackend by inner {
    private var remote: CastRemoteSession? = null
    private var unsubscribe: (() -> Unit)? = null

    // Kept for the hand back: the session clears its own state on disconnect.
    private var remoteTime: Double = 0.0
    private var remotePaused: Boolean = true

    // The volume the viewer wants locally; the local video stays at zero while casting.
    private var localVolume: Float = 1.0f

    private val castListeners: Map<String, MutableList<(Any?) -> Unit>> =
        CAST_EVENTS.associateWith { mutableListOf() }

    private val forwarders: MutableMap<Pair<String, (Any?) -> Unit>, (Any?) -> Unit> = mutableMapOf()

    // A local engine that starts by itself (a late autoplay) is put back to sleep.
    private val keepLocalPaused: (Any?) -> Unit = { if (remote != null) inner.pause() }

    fun casting(): Boolean = remote != null

    /** Move playback to the receiver. A receiver already on this item is followed, not restarted. */
    suspend fun attach(session: CastRemoteSession) {
        val startTime: Double = inner.currentTime()
        val autoplay: Boolean = inner.state() == BackendState.PLAYING

        remote = session
        localVolume = inner.volume()
        inner.pause()
        inner.volume(0f)
        inner.on(CanonicalBackendEvent.PLAY, keepLocalPaused)
        unsubscribe = session.onChange(::onRemote)

        if (session.playsCurrentItem()) {
            remoteTime = session.currentTime()
            remotePaused = session.isPaused()
        } else {
            remoteTime = startTime
            remotePaused = !autoplay
            session.loadCurrentItem(startTime = startTime, autoplay = autoplay)
        }

        fireState()
        fire(CanonicalBackendEvent.TIME_UPDATE)
    }

    /** Bring playback back to the local video at the receiver's last position and play state. */
    fun detach(resume: Boolean) {
        if (remote == null) return

        val time: Double = remoteTime
        val playing: Boolean = !remotePaused

        unsubscribe?.invoke()
        unsubscribe = null
        remote = null
        inner.off(CanonicalBackendEvent.PLAY, keepLocalPaused)
        inner.volume(localVolume)

        if (!resume) return

        inner.currentTime(time)
        fire(CanonicalBackendEvent.TIME_UPDATE)

        if (playing) scope.launch { inner.play() } else fire(CanonicalBackendEvent.PAUSE)
    }

    override suspend fun load(
        url: String,
        opts: LoadOptions,
    ) {
        inner.load(url, opts)
        val session: CastRemoteSession = remote ?: return

        // A queue move during a cast: the next item goes to the receiver; the player's play() starts it.
        remoteTime = 0.0
        remotePaused = true
        session.loadCurrentItem(startTime = 0.0, autoplay = false)
    }

    override suspend fun play() {
        val session: CastRemoteSession = remote ?: return inner.play()
        session.play()
    }

    override fun pause() {
        val session: CastRemoteSession = remote ?: return inner.pause()
        scope.launch { session.pause() }
    }

    override fun stop() {
        if (remote == null) return inner.stop()
        pause()
        currentTime(0.0)
    }

    override fun currentTime(): Double = if (remote != null) remoteTime else inner.currentTime()

    override fun currentTime(seconds: Double) {
        val session: CastRemoteSession = remote ?: return inner.currentTime(seconds)
        remoteTime = seconds
        scope.launch { session.seek(seconds) }
    }

    override fun volume(value: Float) {
        if (remote == null) return inner.volume(value)
        localVolume = value
    }

    override fun volume(): Float = if (remote != null) localVolume else inner.volume()

    override fun state(): BackendState =
        when {
            remote == null -> inner.state()
            remotePaused -> BackendState.PAUSED
            else -> BackendState.PLAYING
        }

    override fun buffered(): Double = if (remote != null) duration() else inner.buffered()

    override fun on(
        event: String,
        fn: (Any?) -> Unit,
    ) {
        if (event !in CAST_EVENTS) return inner.on(event, fn)

        castListeners.getValue(event).add(fn)

        // The local video's own transport events reach the player only while nothing is cast.
        val forwarder: (Any?) -> Unit = { data -> if (remote == null) fn(data) }
        forwarders[event to fn] = forwarder
        inner.on(event, forwarder)
    }

    override fun off(
        event: String,
        fn: (Any?) -> Unit,
    ) {
        if (event !in CAST_EVENTS) return inner.off(event, fn)

        castListeners.getValue(event).remove(fn)
        forwarders.remove(event to fn)?.let { inner.off(event, it) }
    }

    override fun release() {
        unsubscribe?.invoke()
        unsubscribe = null
        remote = null
        inner.release()
    }

    private fun onRemote(change: CastRemoteChange) {
        val session: CastRemoteSession = remote ?: return

        when (change) {
            CastRemoteChange.TIME -> {
                remoteTime = session.currentTime()
                fire(CanonicalBackendEvent.TIME_UPDATE)
            }

            CastRemoteChange.PAUSED -> {
                val paused: Boolean = session.isPaused()
                if (paused == remotePaused) return
                remotePaused = paused
                fireState()
            }

            CastRemoteChange.ENDED -> {
                remotePaused = true
                fire(CanonicalBackendEvent.ENDED)
            }
        }
    }

    // PLAYING as well as PLAY: the bridge moves the player's phase on PLAYING.
    private fun fireState() {
        if (remotePaused) {
            fire(CanonicalBackendEvent.PAUSE)
            return
        }
        fire(CanonicalBackendEvent.PLAY)
        fire(CanonicalBackendEvent.PLAYING)
    }

    private fun fire(event: String) {
        castListeners[event]?.toList()?.forEach { it(null) }
    }

    private companion object {
        val CAST_EVENTS: List<String> =
            listOf(
                CanonicalBackendEvent.PLAY,
                CanonicalBackendEvent.PLAYING,
                CanonicalBackendEvent.PAUSE,
                CanonicalBackendEvent.TIME_UPDATE,
                CanonicalBackendEvent.ENDED,
            )
    }
}
