// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import tv.nomercy.player.core.device.RequestableSource
import tv.nomercy.player.core.device.SourceOffer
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
import tv.nomercy.player.core.events.LoadPreventedPayload
import tv.nomercy.player.core.events.MutationPreventedPayload
import tv.nomercy.player.core.events.PhaseChange
import tv.nomercy.player.core.events.PlayerErrorEvent
import tv.nomercy.player.core.events.PreventReason
import tv.nomercy.player.core.events.Subscription
import tv.nomercy.player.core.media.MediaList
import tv.nomercy.player.core.media.PlayerMediaList
import tv.nomercy.player.core.media.PlaylistItem
import tv.nomercy.player.core.player.BufferState
import tv.nomercy.player.core.player.MutationGuards
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.core.player.PlayerPhase
import tv.nomercy.player.core.player.RecoveryLimits
import tv.nomercy.player.core.player.RepeatState
import tv.nomercy.player.core.player.ShuffleState
import tv.nomercy.player.core.player.VolumeState
import tv.nomercy.player.core.player.guards
import tv.nomercy.player.core.plugin.HostUrls
import tv.nomercy.player.core.plugin.PluginAdvisoryNotice
import tv.nomercy.player.core.ports.EngineFailure
import tv.nomercy.player.core.ports.LatestSeek
import tv.nomercy.player.core.ports.LoadOptions
import tv.nomercy.player.core.ports.MediaBackend
import tv.nomercy.player.core.report.ReportLog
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
	/** What the report of this player needs from the events that passed. */
	internal val reportLog: ReportLog = ReportLog { playbackItem?.title }.also { log -> emitter.onAll(log::note) }

	internal val ownedScope: Lazy<CoroutineScope> =
		lazy {
			CoroutineScope(
				SupervisorJob() +
					CoroutineExceptionHandler { _, failure ->
						emit(CoreEvents.Error, coroutineFailure(failure).asEvent())
					},
			)
		}

	public fun <T> emit(
		key: EventKey<T>,
		data: T,
	) {
		if (key == CoreEvents.Fatal) stopFailedLoad(playbackItem)
		emitter.emit(key, data)
	}

	public fun <T> on(
		key: EventKey<T>,
		fn: (T) -> Unit,
	): Subscription = emitter.on(key, fn)

	public suspend fun <T> dispatchBefore(
		key: EventKey<BeforeEvent<T>>,
		data: T,
	): BeforeDispatchResult<T> = emitter.dispatchBefore(key, data, beforeEventTimeoutMs)

	// How long the listeners of one before-event may hold it. Set from PlayerConfig at setup.
	internal var beforeEventTimeoutMs: Long = EventEmitter.DEFAULT_BEFORE_TIMEOUT_MS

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
		if (next == PlayerPhase.STOPPED || next == PlayerPhase.DISPOSING) bufferState = BufferState.IDLE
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

	// A pause hides a stall without feeding the engine. Resume reveals it
	// unless data arrived meanwhile. Opening a source still shows loading.
	public var bufferState: BufferState = BufferState.IDLE
		get() = if (playState == PlayState.PAUSED && field == BufferState.STALLED) BufferState.IDLE else field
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
	internal val seekPosition = LatestSeek()
	public var internalDuration: Double = 0.0
	public var playbackRate: Double = 1.0
	internal var seekStep: Double = SKIP_SECONDS
	internal var volumeStep: Int = VOLUME_STEP

	// Latches so itemEndingSoon fires once per item rather than on every time
	// update inside the window. Cleared by load().
	public var itemEndingSoonEmitted: Boolean = false

	public var queue: PlayerMediaList<PlaylistItem> = MediaList()
		internal set

	// What has already played, for a back button that works after a shuffle
	// reordered the queue underneath it.
	public var backlog: PlayerMediaList<PlaylistItem> = MediaList()
		internal set

	public var queueWired: Boolean = false

	public var repeatState: RepeatState = RepeatState.OFF
	public var shuffleState: ShuffleState = ShuffleState.OFF

	public var auth: AuthController? = null
	internal var urls: HostUrls? = null
	internal val streams = StreamPlayback()

	/** Chooses from the offer of an item. A context without a player around it plays the url of an item. */
	internal var offers: OfferedSources? = null
	internal var nextSource: NextSource? = null

	/** Whether the source that plays is one the server makes for this item, whose playlist is open while it works. */
	public val playsRequestedSource: Boolean
		get() = offers?.held?.session?.playing is RequestableSource

	// Set while next() has a load in flight; claims an engine failure that carries a status.
	internal var loadFailureHandler: (suspend (EngineFailure) -> Boolean)? = null

	// The player's refreshAuth, so a load can refresh without holding the player.
	internal var authRefresher: (suspend () -> Boolean)? = null

	internal var recoveryLimits: () -> RecoveryLimits = { RecoveryLimits() }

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

	internal var chosenAudioLanguage: String? = null

	/** Choose before prepare so the first audible frame uses the viewer's language. */
	public var preferredAudioLanguageFor: (PlaylistItem) -> String? = { chosenAudioLanguage }

	// The one path from an item to the engine. Every transport route ends up
	// here, so authorisation and the ending-soon latch are handled once instead
	// of at each call site.
	// Which item the engine currently holds, so play() can tell an engine
	// that has something loaded from one that has nothing.
	public var loadedItemId: String? = null

	public var loadedItem: PlaylistItem? = null
		private set

	internal var loadingItem: PlaylistItem? = null

	// A title that never played fails without a pause.
	internal var playedItemId: String? = null
	internal var gaveUp: Int? = null
	internal var canResume: Boolean = false
	internal var resumePlayback: suspend () -> Unit = { backend?.play() }
	internal val missingTail: MissingTail by lazy { MissingTail(this) }
	internal var failedOpen: PlaylistItem? = null

	/** The item the engine works on: the one a load is opening, else the one it holds. */
	public val engineItem: PlaylistItem?
		get() = loadingItem ?: loadedItem

	// A thrown open leaves the previous item mounted. Only the failed title can be retried.
	internal val playbackItem: PlaylistItem?
		get() = failedOpen ?: engineItem ?: queue.current()

	/** Called when the engine holds another item, by a load or by a second engine that took over. */
	public var onItemLoaded: () -> Unit = {}

	internal fun refreshItem(item: PlaylistItem) {
		val list: PlayerMediaList<PlaylistItem> = queue
		if (list is MediaList) list.refresh(item) else list.replaceItem(item.id, item)
		if (loadedItemId == item.id) loadedItem = item
	}

	// A direct load can leave the cursor on another item. Only a later move makes the position stale.
	private var cursorAtLoad: String? = null

	internal fun mediaIsStale(): Boolean {
		if (phase == PlayerPhase.STOPPED) return true
		val current: PlaylistItem? = queue.current()
		if (current == null || current.id == cursorAtLoad) return false
		return loadedItemId != null && current.id != loadedItemId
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
		if (opts.slot == "next") return prerollItem(item, opts)
		loadSource(item, opts)
	}

	// From the engine's load start until it has read the item.
	internal var isOpening: Boolean = false
	internal var isReadyOwed: Boolean = false

	private fun announceReady() {
		if (isOpening) isReadyOwed = true else emit(CoreEvents.MediaReady, Unit)
	}

	// Loads run one at a time in call order; a call that a newer one replaced
	// is dropped when its turn comes, so the engine ends on the latest item.
	private var loadEpoch: Int = 0
	private var engineLoad: Int = 0
	internal val replacingSource: Boolean get() = loadTurn.isLocked && engineLoad != loadEpoch
	private var opening: Job? = null
	internal var halts: Int = 0
	internal var pendingPlay: Int? = null
	internal var playPending: Boolean = false
		set(value) {
			if (field == value) return
			field = value
			if (phase != PlayerPhase.DISPOSING && phase != PlayerPhase.DISPOSED) emit(CoreEvents.PlayPending, value)
		}

	internal fun endPlayback() {
		loadFade.finish()
		seekPosition.clear()
		playState = PlayState.STOPPED
		halts++
		loadEpoch++
		playPending = false
		loadingItem = null
		isReadyOwed = false
		isOpening = false
		loadFailureHandler = null
		failedOpen = null
		loadedItemId = null
		loadedItem = null
		opening?.cancel()
		streams.release()
	}

	// How many loads were asked for so far; a changed count means someone loaded.
	internal val loadsRequested: Int get() = loadEpoch
	internal val loadTurn: Mutex = Mutex()
	internal val loadFade: LoadFade = LoadFade()

	// A beforeLoad listener dropped the last load.
	internal var isLoadRefused: Boolean = false

	/**
	 * The engine that will play this item, or the reason it cannot be played.
	 *
	 * Both refusals used to be silence. An item with no url reached the engine
	 * as an empty string, and a player built without a backend took the load,
	 * recorded the item and played nothing — the caller was told the media was
	 * ready either way.
	 */
	private fun engineFor(item: PlaylistItem): MediaBackend {
		val hasOffer: Boolean = offers != null && item.offer != null
		if (item.url.isBlank() && !hasOffer) {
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

	// A load a newer one replaced is no failed start of its item, and after a source of an offer another one may follow.
	internal fun reportItemFailed(
		item: PlaylistItem,
		cause: Throwable,
		turn: LoadTurn,
	) {
		if (turn.number != loadEpoch || turn.kind == LoadKind.NEXT_SOURCE) return
		emitItemFailed(item, cause)
	}

	/** Null: a newer load came while the server was asked for a source. */
	private suspend fun sourceFor(
		item: PlaylistItem,
		opts: LoadOptions,
		turn: LoadTurn,
	): Pair<String, LoadOptions>? {
		val offer: SourceOffer? = item.offer
		val offers: OfferedSources? = offers
		if (offers == null || offer == null) {
			offers?.leaveItem()
			return signedSource(item, item.url, opts)
		}
		return offers
			.startOf(item, offer, opts, turn)
			?.let { start -> signedSource(item, start.url, opts.startingWith(start)) }
	}

	/** The url for a second engine that opens [item] before it plays. Null: there is none before its load. */
	public fun secondaryUrl(item: PlaylistItem): String? {
		val offer: SourceOffer = item.offer ?: return item.url.ifBlank { null }
		return offers?.prepare(item, offer)
	}

	// What plays now from the item's offer, else the version a load would ask for.
	internal fun sourceUrl(item: PlaylistItem): String? {
		val offer: SourceOffer = item.offer ?: return item.url.ifBlank { null }
		return offers
			?.held
			?.takeIf { it.offer == offer }
			?.start
			?.url
			?: offers?.versionOf(offer, 0.0, null)?.url
			?: item.url.ifBlank { null }
	}

	/** The second engine took over with [item], without a load. */
	public fun itemSwappedIn(item: PlaylistItem) {
		gaveUp = null
		failedOpen = null
		rememberLoaded(item)
		// The incoming item gets its own ending-soon warning: a swap is no load, which is what cleared it.
		itemEndingSoonEmitted = false
		offers?.swappedIn(item)
		onItemLoaded()
	}

	/** Prepares the source a later load of [item] will ask for, so that load starts at once. */
	public fun prerollItem(
		item: PlaylistItem,
		opts: LoadOptions = LoadOptions(),
	) {
		val (url: String, options: LoadOptions) = prerollSourceFor(item, opts) ?: return
		backend?.prerollSource(url, options)
	}

	public fun isItemPrerolled(
		item: PlaylistItem,
		opts: LoadOptions = LoadOptions(),
	): Boolean {
		val (url: String, options: LoadOptions) = prerollSourceFor(item, opts) ?: return false
		return backend?.isSourcePrerolled(url, options) ?: false
	}

	// False when the engine holds nothing new: a newer load replaced this one,
	// or a beforeLoad listener refused it.
	internal suspend fun loadSource(
		item: PlaylistItem,
		opts: LoadOptions = LoadOptions(),
		kind: LoadKind = LoadKind.ITEM,
		playWhenReady: Boolean = opts.autoplay,
		onFailure: (suspend (EngineFailure) -> Boolean)? = null,
	): Boolean {
		val turn = LoadTurn(++loadEpoch, kind, halts)
		loadFade.finish()
		if (kind == LoadKind.ITEM) loadFailureHandler = onFailure
		offers?.stopAsking()
		val opened = duringLoad(turn, opts, playWhenReady) { openSource(item, opts, turn) }
		if (!opened || turn.number != loadEpoch) return false
		if (opts.fadeIn > 0) backend?.let { engine -> loadFade.start(engine, opts.fadeIn) }
		if (turn.number != loadEpoch) return false
		if (kind == LoadKind.ITEM) announceReady()
		return turn.number == loadEpoch
	}

	// Stop owns the open operation, never the caller's coroutine.
	private suspend fun openSource(
		item: PlaylistItem,
		opts: LoadOptions,
		turn: LoadTurn,
	): Boolean =
		coroutineScope {
			val load = async(start = CoroutineStart.UNDISPATCHED) { loadNow(item, opts, turn) }
			opening = load
			try {
				load.join()
				turn.number == loadEpoch && load.await()
			} finally {
				opening = null
			}
		}

	private suspend fun loadNow(
		requested: PlaylistItem,
		opts: LoadOptions,
		turn: LoadTurn,
	): Boolean {
		val (selected, resolved) = acceptedLoad(requested, opts, turn) ?: return false

		failedOpen = null
		// A retry still owes the first open its readiness announcement.
		if (turn.kind == LoadKind.ITEM) {
			playedItemId = null
			isReadyOwed = false
		}
		loadingItem = selected
		seekPosition.clear()
		engineLoad = turn.number
		val isStarted: Boolean =
			try {
				startEngine(selected, resolved, turn)
			} finally {
				loadingItem = null
			}
		val obsolete: Boolean = gaveUp == turn.number || turn.number != loadEpoch
		if (!isStarted || obsolete) return false

		rememberLoaded(selected)
		if (resolved.autoplay && turn.autoplayAt != halts) backend?.pause()
		itemEndingSoonEmitted = false
		if (turn.kind == LoadKind.ITEM) offers?.loaded()
		onItemLoaded()
		return true
	}

	private fun rememberLoaded(item: PlaylistItem) {
		loadedItemId = item.id
		loadedItem = item
		cursorAtLoad = queue.current()?.id
	}

	// Every way an item can fail to start is announced here, once. False: a newer load came.
	private suspend fun startEngine(
		item: PlaylistItem,
		opts: LoadOptions,
		turn: LoadTurn,
	): Boolean {
		val engine: MediaBackend
		val source: Pair<String, LoadOptions>
		val effective: LoadOptions
		try {
			engine = engineFor(item)
			effective = withAudioLanguage(item, opts)
			source = sourceFor(item, effective, turn) ?: return false
		} catch (cause: CancellationException) {
			throw cause
		} catch (
			@Suppress("TooGenericExceptionCaught") cause: Throwable,
		) {
			reportItemFailed(item, cause, turn)
			throw cause
		}
		return loadOnEngine(engine, source, WantedItem(item, effective, turn))
	}

	private class WantedItem(
		val item: PlaylistItem,
		val opts: LoadOptions,
		val turn: LoadTurn,
	)

	/** The source after the one that did not open. Null: a newer load came. */
	private suspend fun sourceAfterFailed(
		opened: HeldOffer,
		wanted: WantedItem,
		atSeconds: Double,
	): Pair<String, LoadOptions>? {
		try {
			return offers
				?.startAfterFailed(opened, wanted.turn, atSeconds)
				?.let { start -> signedSource(wanted.item, start.url, wanted.opts.startingWith(start)) }
		} catch (nothingLeft: PlayerError) {
			reportItemFailed(wanted.item, nothingLeft, wanted.turn)
			throw nothingLeft
		}
	}

	/** False: a newer load came while the server was asked for another source. */
	private suspend fun loadOnEngine(
		engine: MediaBackend,
		source: Pair<String, LoadOptions>,
		wanted: WantedItem,
	): Boolean {
		val url: String = source.first
		val item: PlaylistItem = wanted.item
		try {
			streams.open(engine, url, source.second)
			return true
		} catch (cause: CancellationException) {
			throw cause
		} catch (
			@Suppress("TooGenericExceptionCaught") cause: Throwable,
		) {
			offers?.offerAfter(cause, wanted.turn)?.let { opened ->
				val next = sourceAfterFailed(opened, wanted, source.second.startSeconds)
				return next != null && loadOnEngine(engine, next, wanted)
			}
			// Any failure loading is the load failing; the shape of it is the
			// engine's business, not this bridge's.
			reportItemFailed(item, cause, wanted.turn)
			// What the engine refused, said in the ecosystem's words. A raw
			// engine exception names a decoder nobody outside this platform has
			// heard of.
			throw thrownByLoad(cause, url, item)
		}
	}
}

private fun PlayerContext.prerollSourceFor(
	item: PlaylistItem,
	opts: LoadOptions,
): Pair<String, LoadOptions>? {
	if ((auth as? ConfigAuthController)?.rewritesUrls == true) return null
	val effective = withAudioLanguage(item, opts.copy(startPositionMs = startPosition(item, opts)))
	val offer: SourceOffer =
		item.offer ?: return item.url.ifBlank { null }?.let { url -> signedNow(item, url, effective) }
	return offers
		?.versionOf(offer, effective.startSeconds, effective.preferredAudioLanguage)
		?.let { start -> signedNow(item, start.url, effective.startingWith(start)) }
}

private fun PlayerContext.startPosition(
	item: PlaylistItem,
	opts: LoadOptions,
): Long =
	when {
		opts.startAt != null && opts.startAt.isSafeSeek() -> (opts.startAt * MILLIS_PER_SECOND).roundToLong()
		opts.startPositionMs > 0L -> opts.startPositionMs
		opts.startFresh -> 0L
		else -> startPositionFor(item)
	}.takeIf { (it / MILLIS_PER_SECOND).isSafeSeek() } ?: 0L

private fun PlayerContext.withAudioLanguage(
	item: PlaylistItem,
	opts: LoadOptions,
): LoadOptions = opts.copy(preferredAudioLanguage = opts.preferredAudioLanguage ?: preferredAudioLanguageFor(item))

// The start a beforeLoad listener left on the event wins over the caller's,
// startFresh included. A 0 is a real start, so it keeps saved progress out.
private fun startingAt(
	opts: LoadOptions,
	startAt: Double?,
): LoadOptions {
	if (startAt == null || !startAt.isSafeSeek()) return opts
	val startMs: Long = (startAt * MILLIS_PER_SECOND).roundToLong().coerceAtLeast(0L)
	return opts.copy(startPositionMs = startMs, startFresh = opts.startFresh || startMs == 0L)
}

private suspend fun PlayerContext.acceptedLoad(
	item: PlaylistItem,
	opts: LoadOptions,
	turn: LoadTurn,
): Pair<PlaylistItem, LoadOptions>? {
	isLoadRefused = false
	val start = startPosition(item, opts)
	val offered = start.takeIf { it > 0L || opts.startAt == 0.0 }?.let { it / MILLIS_PER_SECOND }
	val decision: BeforeDispatchResult<BeforeLoadPayload> =
		dispatchBefore(CoreEvents.BeforeLoad, BeforeLoadPayload(item, startAt = offered))
	if (turn.number != loadsRequested) return null
	if (!decision.prevented) {
		val selected = decision.data.item
		val position = if (selected === item) start else startPosition(selected, opts)
		val change = decision.data.startAt.takeUnless { it == offered }
		return selected to startingAt(opts.copy(startAt = null, startPositionMs = position), change)
	}

	isLoadRefused = true
	val reason = decision.reason ?: PreventReason.ListenerPrevented
	emit(CoreEvents.LoadPrevented, LoadPreventedPayload(reason, decision.cause))
	// Nobody refused this item: a listener took too long, so it failed to start.
	if (reason == PreventReason.DelayTimeout) {
		// The engine can still hold the item before this one.
		loadingItem = item
		try {
			reportItemFailed(item, heldLoadError(item), turn)
		} finally {
			loadingItem = null
		}
	}
	return null
}

private fun PlayerContext.heldLoadError(item: PlaylistItem): PlayerError =
	mediaFormatError(
		CoreErrorCodes.LOAD_FAILED,
		"A beforeLoad listener held the load past the $beforeEventTimeoutMs ms limit.",
		mapOf("id" to item.id),
	)

// A player error from the engine already has its own code; anything else is a failed load.
private fun thrownByLoad(
	cause: Throwable,
	url: String,
	item: PlaylistItem,
): PlayerError =
	cause as? PlayerError ?: MediaFormatError(
		code = CoreErrorCodes.LOAD_FAILED,
		message = "${CoreErrorCodes.LOAD_FAILED}: The backend could not load $url.",
		cause = cause,
		context = mapOf("id" to item.id),
	)

internal fun PlayerContext.rememberAudioLanguage(language: String) {
	chosenAudioLanguage = language.takeUnless { it.isBlank() || it.equals("und", ignoreCase = true) }
}

internal val PlayerContext.wantsPlayback: Boolean
	get() {
		if (loadFailed) return false
		if (loadTurn.isLocked || playPending) return playPending
		return pendingPlay == halts || playState == PlayState.PLAYING
	}

private suspend inline fun PlayerContext.duringLoad(
	turn: LoadTurn,
	opts: LoadOptions,
	playWhenReady: Boolean,
	open: () -> Boolean,
): Boolean {
	var engineOpening = false
	try {
		playPending = playWhenReady
		val opened = loadTurn.withLock { turn.number == loadsRequested && open() }
		// Some engines return before the title is ready and start autoplay themselves.
		engineOpening = opened && opts.autoplay && isOpening
		return opened
	} finally {
		if (turn.number == loadsRequested && !engineOpening) playPending = false
	}
}

// Queues behind every load asked for so far.
internal suspend fun PlayerContext.awaitOpenLoad() {
	while (loadTurn.isLocked) loadTurn.withLock {}
}
