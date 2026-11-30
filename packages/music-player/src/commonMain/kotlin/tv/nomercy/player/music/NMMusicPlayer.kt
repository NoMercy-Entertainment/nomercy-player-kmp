// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.music

import kotlinx.coroutines.CoroutineScope
import tv.nomercy.player.core.controllers.ComposedPlayer
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.media.PlaylistItem
import tv.nomercy.player.core.ports.AudioBackend
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.errors.CoreErrorCodes
import tv.nomercy.player.core.errors.mediaFormatError
import tv.nomercy.player.core.errors.stateError
import tv.nomercy.player.core.ports.CrossfadeCurve
import tv.nomercy.player.core.ports.CrossfadeTransitionStrategy
import tv.nomercy.player.core.ports.TransitionStrategy
import tv.nomercy.player.core.ports.MediaBackend
import tv.nomercy.player.core.ports.TransitionBackend
import tv.nomercy.player.music.cast.CastBackend

// A music player.
//
// It is a core player plus crossfade, which is genuinely the whole difference.
// Transport, queue, volume, plugins and state all come from the core
// composition and are not restated here.
//
// Crossfading is a decision, not just a fade: it goes through the same
// cancellable seam every other player action does, so a plugin can shorten it,
// refuse it, or hold it open while it decides. A gapless album should not be
// crossfaded, and the plugin that knows that is the one holding the tags.
public open class NMMusicPlayer(
    backend: MediaBackend? = null,
    // The same backend again when it can hold two tracks at once.
    //
    // Passed rather than tested for, because asking a MediaBackend whether it is
    // really a TransitionBackend is a cast, and the one rule this library does
    // not bend is that a caller says what it has instead of the library
    // guessing. The convenience constructor below covers the ordinary case.
    private val transitions: TransitionBackend? = null,
    // Where this player's own suspending work runs. Injectable for the same
    // reason core's is: a test that cannot control the scheduler is asserting
    // against whichever thread happened to win.
    scope: CoroutineScope? = null,
    // Names this player, and is what the factory looks it up by.
    id: String = "nmmusic",
) : ComposedPlayer(backend, scope = scope, playerId = id) {

    // An audio backend is both, so a caller with one says so once.
    public constructor(audio: AudioBackend, id: String = "nmmusic") : this(audio, audio, id = id)

    init {
        // Unconditional, unlike the factory's own [register] — a player this
        // class never registered simply is not in [live], and forgetting an
        // id that was never added is a no-op. What forget() closes is the
        // other half: a factory-built player that WAS registered used to have
        // no call site that ever removed it, so it, and everything reachable
        // from it, stayed retained in [live] for the process's whole life.
        // Mirrors NMVideoPlayer's own CoreEvents.Dispose -> unregister wiring.
        on(CoreEvents.Dispose) { forget(playerId) }
    }

    private var crossfadeSeconds: Double = 0.0

    // Whether a consumer picked the transition themselves.
    //
    // Needed because "core's default" and "a consumer who deliberately chose
    // gapless" are the same object otherwise, and setup filling in a crossfade
    // over the second is exactly the overwrite this is meant to avoid.
    private var transitionChosen: Boolean = false

    // Whether a crossfade is running right now.
    //
    // The guard that makes crossfadeTo idempotent. Two overlapping crossfades
    // both drive the same gain, and the loser wins: one ends by setting the
    // outgoing track to silence while the other is still fading it up, so a
    // track disappears mid-song. A second call while one is running is answered
    // rather than queued, because by the time the first ends the second is
    // about a track that is no longer next.
    public open fun isTransitioning(): Boolean = transitioning

    public open fun crossfadeEnabled(): Boolean = crossfadeSeconds > 0.0

    // How long a crossfade takes when the caller does not say.
    //
    // Configured rather than exposed as a getter and setter, matching the web,
    // where it lives in crossfadeDefaults. Zero means off, which is the default
    // and the right one: crossfading by surprise is worse than not crossfading.
    public open fun configureCrossfade(seconds: Double) {
        crossfadeSeconds = seconds.coerceAtLeast(0.0)
    }

    private var transitioning: Boolean = false

    // Fades from what is playing into [next] and reports what happened.
    //
    // Returns true when the crossfade ran. A refusal is not a failure — it means
    // something knew better — so the caller gets false and plays the next track
    // the ordinary way.
    public open suspend fun crossfadeTo(next: PlaylistItem, seconds: Double? = null): Boolean {
        // Refused rather than queued. By the time a running crossfade finishes,
        // a second request is about a track that is no longer the one coming up.
        // A receiver plays one stream: no local crossfade while casting.
        val early: String? = when {
            transitioning -> ALREADY_TRANSITIONING
            (backend() as? CastBackend)?.casting() == true -> CASTING
            else -> null
        }
        if (early != null) return refuse(early)

        rejectWhatCannotBeCrossfaded(next)
        transitioning = true
        try {
            val outcome = dispatchBefore(
                MusicEvents.BeforeCrossfade,
                Crossfade(from = item(), to = next, duration = seconds ?: crossfadeSeconds),
            )
            val resolved: Crossfade = outcome.data
            val engine: TransitionBackend? = transitions

            // Every way this can decline, decided in one place. A listener refusing,
            // a listener shortening it to nothing, and an engine that cannot hold two
            // tracks at once are all the same answer to the caller: false, with a
            // reason. Emitting a start and a completion with nothing between them is
            // what this did before the transition seam existed, and it looked exactly
            // like a working crossfade.
            val refusal: String? = when {
                outcome.prevented -> outcome.reason
                resolved.duration <= 0.0 -> "zero-duration"
                engine == null -> "no-transition-backend"
                else -> null
            }
            if (engine == null || refusal != null) return refuse(refusal)

            emit(MusicEvents.CrossfadeStart, resolved)
            engine.loadSecondary(resolved.to.url)
            engine.primeSecondary()
            engine.crossfade((resolved.duration * MILLIS_PER_SECOND).toLong(), CrossfadeCurve.EQUAL_POWER)

            emit(MusicEvents.CrossfadeComplete, CrossfadeComplete(resolved.to))
            return true
        } finally {
            // In a finally because an engine that throws mid-fade would
            // otherwise leave this player believing it is still transitioning,
            // and every crossfade after it would be refused for the rest of the
            // session.
            transitioning = false
        }
    }

    /**
     * The two ways this is not a refusal at all.
     *
     * They are programming errors the web raises, and folding them into "false
     * with a reason" left a caller to discover from an event that the track it
     * handed over had no url. Every other way a crossfade declines stays a
     * refusal.
     */
    private fun rejectWhatCannotBeCrossfaded(next: PlaylistItem) {
        if (next.url.isBlank()) {
            throw mediaFormatError(
                CoreErrorCodes.MISSING_URL,
                "crossfadeTo(item) requires item.url to be present.",
                mapOf("id" to next.id),
            )
        }

        val engine: TransitionBackend = transitions ?: return
        if (!engine.supportsCrossfade()) {
            throw stateError(
                CoreErrorCodes.CROSSFADE_UNSUPPORTED,
                "crossfadeTo() requires a backend with dual-playback support — " +
                    "the active backend returned supportsCrossfade() == false.",
            )
        }
    }

    private fun refuse(reason: String?): Boolean {
        emit(MusicEvents.CrossfadePrevented, CrossfadePrevented(reason))
        return false
    }

    // Puts a backend in front of the current one and returns the undo; the cast sender's seam (web `_wrapBackend`).
    internal fun wrapBackend(wrap: (MediaBackend) -> MediaBackend): () -> Unit {
        val inner: MediaBackend = backend() ?: return {}
        val outer: MediaBackend = wrap(inner)
        bridge.detach(inner)
        context.backend = outer
        bridge.attach(outer)

        return {
            if (context.backend === outer) {
                bridge.detach(outer)
                context.backend = inner
                bridge.attach(inner)
            }
        }
    }

    public open fun announceBackend(kind: String) {
        emit(MusicEvents.BackendChanged, AudioBackendChange(kind))
    }

    // Music defaults, applied where the caller left a gap.
    //
    // A music player that crossfades out of the box is what everyone expects,
    // and a video player that did would be wrong — which is exactly why the
    // default lives here rather than in core.
    //
    // Only where absent. A consumer who configured three seconds asked for three
    // seconds, and a library that overwrote it at setup would be answering a
    // question nobody asked.
    override suspend fun setup(config: PlayerConfig) {
        super.setup(config)
        if (crossfadeSeconds <= 0.0) crossfadeSeconds = config.crossfadeTailSeconds
        if (!transitionChosen) {
            val filled = CrossfadeTransitionStrategy(
                leadSeconds = config.crossfadeLeadSeconds,
                tailSeconds = config.crossfadeTailSeconds,
            )
            super.setTransitionStrategy(filled)
        }
    }

    // Overridden only to remember that the choice was made. A consumer who picks
    // gapless has picked something, and setup must not read that as a gap.
    override fun setTransitionStrategy(strategy: TransitionStrategy) {
        transitionChosen = true
        super.setTransitionStrategy(strategy)
    }

    public companion object {
        private const val MILLIS_PER_SECOND = 1000.0

        private const val ALREADY_TRANSITIONING = "already-transitioning"

        private const val CASTING = "casting"

        // The players the factory built, by id.
        //
        // Only the factory's. A consumer who constructs one directly is doing
        // something deliberate — a preview scrubber, a second engine under test
        // — and a library that silently added it to a shared registry would hand
        // it to the next caller asking for a player by that name.
        private val live: MutableMap<String, NMMusicPlayer> = mutableMapOf()

        public fun instances(): List<NMMusicPlayer> = live.values.toList()

        public fun byId(id: String): NMMusicPlayer? = live[id]

        internal fun register(player: NMMusicPlayer) {
            live[player.playerId] = player
        }

        // Called automatically on CoreEvents.Dispose (see init above), and
        // exposed for a host or a test that wants to remove an id without
        // waiting on dispose to run. Idempotent: removing an id that was
        // never registered is a no-op.
        public fun forget(id: String) {
            live.remove(id)
        }
    }
}
