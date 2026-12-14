// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import tv.nomercy.player.core.errors.CoreErrorCodes
import tv.nomercy.player.core.errors.ErrorScope
import tv.nomercy.player.core.errors.MediaFormatError
import tv.nomercy.player.core.errors.PlayerError
import tv.nomercy.player.core.errors.mediaFormatError
import tv.nomercy.player.core.errors.stateError
import tv.nomercy.player.core.events.BeforeDispatchResult
import tv.nomercy.player.core.events.BeforeEvent
import tv.nomercy.player.core.events.BeforeLoadPayload
import tv.nomercy.player.core.events.BeforeMutationPayload
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.EventEmitter
import tv.nomercy.player.core.events.EventKey
import tv.nomercy.player.core.events.ItemFailed
import tv.nomercy.player.core.events.LoadPreventedPayload
import tv.nomercy.player.core.events.MutationPreventedPayload
import tv.nomercy.player.core.events.PhaseChange
import tv.nomercy.player.core.events.PlayerErrorEvent
import tv.nomercy.player.core.events.PreventReason
import tv.nomercy.player.core.events.Subscription
import tv.nomercy.player.core.media.MediaList
import tv.nomercy.player.core.media.PlaylistItem
import tv.nomercy.player.core.player.BufferState
import tv.nomercy.player.core.player.MutationGuards
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.core.player.PlayerPhase
import tv.nomercy.player.core.player.RepeatState
import tv.nomercy.player.core.player.ShuffleState
import tv.nomercy.player.core.player.VolumeState
import tv.nomercy.player.core.player.guards
import tv.nomercy.player.core.plugin.PluginAdvisoryNotice
import tv.nomercy.player.core.ports.LoadOptions
import tv.nomercy.player.core.ports.MediaBackend
import kotlin.math.roundToLong

private const val FULL_VOLUME = 100
private const val MILLIS_PER_SECOND = 1000.0

// The one thing every controller reads and writes.
//
// Controllers own no state of their own. Transport, volume, time and queue all
// mutate this object, which is why a volume change made from the transport path
// and one made from a plugin cannot disagree — there is only one copy.
//
// It is deliberately a bag of open fields rather than a set of accessors. The
// controllers are its API; wrapping every field in a getter and setter would add
// a layer whose only job is to be passed through.
@Suppress("TooManyFunctions")
public class PlayerContext(
    public val emitter: EventEmitter<Unit> = EventEmitter(),
    public var backend: MediaBackend? = null,
) {
    public fun <T> emit(
        key: EventKey<T>,
        data: T,
    ): Unit = emitter.emit(key, data)

    public fun <T> on(
        key: EventKey<T>,
        fn: (T) -> Unit,
    ): Subscription = emitter.on(key, fn)

    public suspend fun <T> dispatchBefore(
        key: EventKey<BeforeEvent<T>>,
        data: T,
    ): BeforeDispatchResult<T> = emitter.dispatchBefore(key, data)

    public fun dispatching(): List<String> = emitter.dispatching()

    // Which mutations announce themselves. Set from PlayerConfig at setup.
    public var mutationGuards: MutationGuards = MutationGuards.Default

    // Consulted before a guarded mutation happens, and told what to do about it.
    //
    // CoreEvents.BeforeMutation and CoreEvents.MutationPrevented were both
    // declared, both carried payloads, and were emitted by nothing at all, so
    // mutationGuards was a config field with no behaviour and a plugin
    // subscribing to beforeMutation heard nothing ever.
    //
    // Returns whether to proceed. False also announces WHY, because a caller
    // that silently did nothing is a mutation a consumer has no way to find out
    // was refused.
    public fun guardMutation(
        method: String,
        args: List<Any?> = emptyList(),
    ): Boolean {
        if (!mutationGuards.guards(method)) return true

        val stack: List<String> = dispatching()
        advisories(method, phase, stack).forEach(::emitAdvisory)

        val outcome: BeforeDispatchResult<BeforeMutationPayload> =
            emitter.dispatchBeforeSync(
                CoreEvents.BeforeMutation,
                BeforeMutationPayload(method = method, args = args, phase = phase, dispatchStack = stack),
            )
        if (!outcome.prevented) return true

        emit(
            CoreEvents.MutationPrevented,
            MutationPreventedPayload(method = method, reason = outcome.reason.orEmpty()),
        )
        return false
    }

    // What the registered plugins have said about this method, supplied by
    // whoever owns the registry. Empty by default so a context built without
    // one — every test that does not care — behaves as it always did.
    public var advisories: (String, PlayerPhase, List<String>) -> List<PluginAdvisoryNotice> = { _, _, _ ->
        emptyList()
    }

    // Advisories are fired BEFORE the guard rather than after it, so one is
    // raised whether or not a listener goes on to refuse the action. An
    // advisory is a report about the call being made, not about its outcome.
    private fun emitAdvisory(notice: PluginAdvisoryNotice) {
        emit(
            CoreEvents.Error,
            PlayerErrorEvent(
                code = notice.code,
                message = notice.message,
                severity = notice.severity,
                scope = ErrorScope.plugin(notice.pluginId),
                context = mapOf("method" to notice.method),
            ),
        )
    }

    // The single writer of phase. Everything that changes it goes through
    // transitionPhase, so the phase event cannot be missed by a caller who
    // assigned the field directly.
    public var phase: PlayerPhase = PlayerPhase.IDLE
        private set

    public fun transitionPhase(next: PlayerPhase) {
        val from: PlayerPhase = phase
        if (from == next) return
        phase = next
        emit(CoreEvents.Phase, PhaseChange(from, next))
    }

    // Refuses the two states where a transport call cannot mean anything, and
    // says which one it was: "not set up yet" and "already disposed" are
    // different bugs in the calling code.
    public fun assertReady() {
        if (phase == PlayerPhase.IDLE) {
            throw stateError(CoreErrorCodes.NOT_READY, "The player has not been set up yet.")
        }
        if (phase == PlayerPhase.DISPOSING || phase == PlayerPhase.DISPOSED) {
            throw stateError(CoreErrorCodes.DISPOSED, "The player has been disposed.")
        }
    }

    // Why the picture is not moving, when it is not moving.
    //
    // A chrome shows different things for these: a spinner over a black frame
    // while a source loads, a spinner over the last frame while a seek lands,
    // and — the one that matters — a stall badge when the buffer ran dry
    // mid-playback, which is the difference between "wait a moment" and "your
    // connection is not keeping up".
    public var bufferState: BufferState = BufferState.IDLE
        set(value) {
            if (field == value) return
            field = value
            onBufferStateChange?.invoke()
        }

    /**
     * Told whenever [bufferState] moves, so the snapshot cannot fall behind it.
     *
     * A hook rather than an event: the raise is carried by `backend:waiting` and
     * `backend:stalled`, and the CLEAR is carried by nothing the web contract
     * has. Adding `backend:canplay` to publish it was rejected by the conformance
     * gate, correctly — inventing API to move a field is how two ecosystems come
     * apart. So the field announces itself, internally, and a player paused
     * before its first frame stops reporting LOADING over a stream that is ready.
     */
    public var onBufferStateChange: (() -> Unit)? = null

    public var playState: PlayState = PlayState.IDLE

    // 0..100, the public scale. The backend's own is 0..1 and the conversion
    // happens once, at the call into it.
    public var volumeState: VolumeState = VolumeState.UNMUTED
    public var internalVolume: Int = FULL_VOLUME
    public var volumeBeforeMute: Int = FULL_VOLUME

    public var internalCurrentTime: Double = 0.0
    public var internalDuration: Double = 0.0
    public var playbackRate: Double = 1.0

    // Latches so itemEndingSoon fires once per item rather than on every time
    // update inside the window. Cleared by load().
    public var itemEndingSoonEmitted: Boolean = false

    public val queue: MediaList<PlaylistItem> = MediaList()

    // What has already played, for a back button that works after a shuffle
    // reordered the queue underneath it.
    public val backlog: MediaList<PlaylistItem> = MediaList()

    public var queueWired: Boolean = false

    public var repeatState: RepeatState = RepeatState.OFF
    public var shuffleState: ShuffleState = ShuffleState.OFF

    public var auth: AuthController? = null

    // Set while next() has a load in flight; claims an engine failure that carries a status.
    internal var loadFailureHandler: (suspend (tv.nomercy.player.core.ports.EngineFailure) -> Boolean)? = null

    // The player's refreshAuth, so a load can refresh without holding the player.
    internal var authRefresher: (suspend () -> Boolean)? = null

    /**
     * Where an item should begin when nothing asked for a position.
     *
     * A seam rather than a field on the item, because saved progress and the
     * rules for ignoring it (near the end, mostly watched) belong to the
     * library that knows what an item is — core's [PlaylistItem] has neither a
     * position nor a runtime. Resuming by seeking after the engine is ready is
     * not the same thing: the engine loads from zero first, which for a live
     * transcode means requesting media the encoder was never asked to produce.
     */
    public var startPositionFor: (PlaylistItem) -> Long = { 0L }

    /**
     * The audio language the viewer last chose, before any track list exists
     * for this item — the same seam as [startPositionFor] and for the same
     * reason: a backend that only learns the preference once its own track
     * list has announced has already started the wrong one, and correcting it
     * afterward is an audible switch and a re-buffer, not a silent choice made
     * up front. Owner ruling 2026-08-29: the player must pick the right
     * language track no matter what the encode made the default.
     */
    public var preferredAudioLanguageFor: (PlaylistItem) -> String? = { null }

    // An explicit value on the incoming LoadOptions wins over the per-item
    // seams above. A recovery reload knows where it was, and asking the item
    // again would send it back to its saved progress; a cast handoff naming
    // what the sender was listening to likewise outranks the viewer's own
    // stored language preference.
    private fun effectiveLoadOptions(
        item: PlaylistItem,
        opts: LoadOptions,
    ): LoadOptions =
        opts.copy(
            // startFresh keeps a 0 as 0: next and previous begin the incoming
            // item at its start, not at its saved progress.
            startPositionMs =
                when {
                    opts.startPositionMs > 0L -> opts.startPositionMs
                    opts.startFresh -> 0L
                    else -> startPositionFor(item)
                },
            preferredAudioLanguage = opts.preferredAudioLanguage ?: preferredAudioLanguageFor(item),
        )

    // The one path from an item to the engine. Every transport route ends up
    // here, so authorisation and the ending-soon latch are handled once instead
    // of at each call site.
    // Which item the engine currently holds, so play() can tell an engine
    // that has something loaded from one that has nothing.
    public var loadedItemId: String? = null

    // The item itself, not only its id.
    //
    // Recovery reloads what was playing, and it used to find that through
    // queue.current() alone — so an item handed straight to load() had nothing
    // to come back to and could not be recovered at all. The id was already
    // kept here; the item is what a reload needs.
    public var loadedItem: PlaylistItem? = null
        private set

    // Whether the engine is holding an item the cursor has already moved off.
    //
    // advanceTo() moves the cursor before the media, so for the length of a
    // mount the OUTGOING source is still attached and still reporting its own
    // position. Reading those as the incoming item's position is how one
    // episode's end position gets written against the next one.
    //
    // False until the first load: a caller driving an engine without ever
    // going through load() has no loaded item to be stale against, and its
    // position updates must keep flowing.
    internal fun mediaIsStale(): Boolean {
        val loaded: String = loadedItemId ?: return false
        val current: PlaylistItem = queue.current() ?: return false
        return current.id != loaded
    }

    // The load has settled by the time this returns: the engine holds the source
    // and will accept a seek. That is what anything continuing a load waits for
    // — hiding a poster, restoring a saved position, or reconciling to another
    // device's position before starting.
    //
    // It used to be announced from the first-frame branch instead, which reads
    // plausibly and is a deadlock: a caller waiting for it before playing waits
    // for something that only happens once playing has already started.
    public suspend fun load(
        item: PlaylistItem,
        opts: LoadOptions = LoadOptions(),
    ) {
        if (loadQuietly(item, opts)) emit(CoreEvents.MediaReady, Unit)
    }

    // Loads run one at a time in call order; a call that a newer one replaced
    // is dropped when its turn comes, so the engine ends on the latest item.
    private var loadEpoch: Int = 0

    // How many loads were asked for so far; a changed count means someone loaded.
    internal val loadsRequested: Int get() = loadEpoch
    private val loadTurn: Mutex = Mutex()

    // The same load with the announcement left to the caller.
    //
    // For the one caller that has to announce later: starting playback on an
    // empty player loads first, and in the reference the engine is kicked while
    // that load is still settling — so readiness is reported after playback has
    // begun, not before it. Announcing from here would put it first and change
    // an ordering a chrome can see.

    /**
     * The engine that will play this item, or the reason it cannot be played.
     *
     * Both refusals used to be silence. An item with no url reached the engine
     * as an empty string, and a player built without a backend took the load,
     * recorded the item and played nothing — the caller was told the media was
     * ready either way.
     */
    private fun engineFor(item: PlaylistItem): MediaBackend {
        if (item.url.isBlank()) {
            throw mediaFormatError(
                CoreErrorCodes.MISSING_URL,
                "load(item) requires item.url to be present.",
                mapOf("id" to item.id),
            )
        }

        return backend ?: throw stateError(
            CoreErrorCodes.BACKEND_MISSING,
            "No backend wired — backend() returned null.",
        )
    }

    // A load a newer one replaced is no failed start of its item.
    private fun reportItemFailed(
        item: PlaylistItem,
        cause: Throwable,
        epoch: Int,
    ) {
        if (epoch != loadEpoch) return
        emitItemFailed(item, cause)
    }

    /** Emits itemFailed; a cause that is no PlayerError is wrapped as core:media/load-failed. */
    internal fun emitItemFailed(
        item: PlaylistItem,
        cause: Throwable,
    ) {
        val error: PlayerError =
            cause as? PlayerError ?: MediaFormatError(
                code = CoreErrorCodes.LOAD_FAILED,
                message = "${CoreErrorCodes.LOAD_FAILED}: ${cause.message ?: "The media failed to load."}",
                cause = cause,
                context = mapOf("id" to item.id),
            )
        emit(CoreEvents.ItemFailed, ItemFailed(item, error))
    }

    private fun sourceFor(
        item: PlaylistItem,
        opts: LoadOptions,
    ): Pair<String, LoadOptions> {
        val effective: LoadOptions = effectiveLoadOptions(item, opts)
        val url: String = auth?.transformUrl(item.url) ?: item.url

        // The engine's own requests, authorised.
        //
        // The url is signed above and that covers exactly one request: an HLS
        // engine resolves the child playlists and segments named inside the
        // manifest relative to it, which drops a query parameter, so everything
        // after the first request goes out bare. Asked per url so a public item
        // in the same queue is fetched with nothing attached.
        val authorised: LoadOptions =
            auth
                ?.requestHeaders(url)
                ?.takeIf { headers -> headers.isNotEmpty() }
                ?.let { headers -> effective.copy(headers = effective.headers + headers) }
                ?: effective
        return url to authorised
    }

    /** Prepares the source a later load of [item] will ask for, so that load starts at once. */
    public fun prerollItem(
        item: PlaylistItem,
        opts: LoadOptions = LoadOptions(),
    ) {
        if (item.url.isBlank()) return
        val (url: String, authorised: LoadOptions) = sourceFor(item, opts)
        backend?.prerollSource(url, authorised)
    }

    public fun isItemPrerolled(
        item: PlaylistItem,
        opts: LoadOptions = LoadOptions(),
    ): Boolean {
        if (item.url.isBlank()) return false
        val (url: String, authorised: LoadOptions) = sourceFor(item, opts)
        return backend?.isSourcePrerolled(url, authorised) ?: false
    }

    // False when the engine holds nothing new: a newer load replaced this one,
    // or a beforeLoad listener refused it.
    internal suspend fun loadQuietly(
        item: PlaylistItem,
        opts: LoadOptions = LoadOptions(),
    ): Boolean {
        val epoch: Int = ++loadEpoch
        return loadTurn.withLock {
            if (epoch != loadEpoch) false else loadNow(item, opts, epoch)
        }
    }

    // The start a beforeLoad listener left on the event wins over the caller's,
    // startFresh included. A 0 is a real start, so it keeps saved progress out.
    private fun startingAt(
        opts: LoadOptions,
        startAt: Double?,
    ): LoadOptions {
        if (startAt == null) return opts
        val startMs: Long = (startAt * MILLIS_PER_SECOND).roundToLong().coerceAtLeast(0L)
        return opts.copy(startPositionMs = startMs, startFresh = opts.startFresh || startMs == 0L)
    }

    @Suppress("ReturnCount")
    private suspend fun loadNow(
        item: PlaylistItem,
        opts: LoadOptions,
        epoch: Int,
    ): Boolean {
        // Announced before the engine sees anything, and refusable.
        //
        // CoreEvents.BeforeLoad was declared, catalogued and given a payload,
        // and dispatched by no code path at all, so a consumer following the
        // documentation to cancel or rewrite a load had nothing to hook.
        //
        // The listener may replace the item as well as refuse it — a plugin
        // that resolves the media URL late does it here.
        val decision: BeforeDispatchResult<BeforeLoadPayload> =
            // `source` stays null until LoadOptions carries one. The reference
            // forwards opts.source here; the native LoadOptions has no such
            // field yet, and inventing a value would be worse than the absence
            // — a listener switching on it would branch on a fiction.
            dispatchBefore(
                CoreEvents.BeforeLoad,
                BeforeLoadPayload(
                    item = item,
                    source = null,
                    startAt = opts.startPositionMs.takeIf { it > 0L }?.let { it / MILLIS_PER_SECOND },
                ),
            )

        if (decision.prevented) {
            emit(
                CoreEvents.LoadPrevented,
                LoadPreventedPayload(reason = decision.reason ?: PreventReason.ListenerPrevented),
            )
            return false
        }

        @Suppress("NAME_SHADOWING")
        val item: PlaylistItem = decision.data.item

        startEngine(item, startingAt(opts, decision.data.startAt), epoch)

        loadedItemId = item.id
        loadedItem = item
        itemEndingSoonEmitted = false
        return true
    }

    // Every way an item can fail to start is announced here, once.
    private suspend fun startEngine(
        item: PlaylistItem,
        opts: LoadOptions,
        epoch: Int,
    ) {
        val engine: MediaBackend
        val source: Pair<String, LoadOptions>
        try {
            engine = engineFor(item)
            source = sourceFor(item, opts)
        } catch (cause: CancellationException) {
            throw cause
        } catch (
            @Suppress("TooGenericExceptionCaught") cause: Throwable,
        ) {
            reportItemFailed(item, cause, epoch)
            throw cause
        }
        loadOnEngine(engine, source, item, epoch)
    }

    private suspend fun loadOnEngine(
        engine: MediaBackend,
        source: Pair<String, LoadOptions>,
        item: PlaylistItem,
        epoch: Int,
    ) {
        val url: String = source.first
        try {
            engine.load(url, source.second)
        } catch (cause: CancellationException) {
            throw cause
        } catch (
            @Suppress("TooGenericExceptionCaught") cause: Throwable,
        ) {
            // Any failure loading is the load failing; the shape of it is the
            // engine's business, not this bridge's.
            reportItemFailed(item, cause, epoch)
            // What the engine refused, said in the ecosystem's words. A raw
            // engine exception names a decoder nobody outside this platform has
            // heard of.
            throw mediaFormatError(
                CoreErrorCodes.LOAD_FAILED,
                "The backend could not load $url.",
                mapOf("id" to item.id),
            ).also { it.addSuppressed(cause) }
        }
    }
}
