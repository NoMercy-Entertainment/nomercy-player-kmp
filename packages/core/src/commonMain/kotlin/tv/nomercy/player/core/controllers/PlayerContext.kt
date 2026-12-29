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
import tv.nomercy.player.core.events.ItemFailed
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
import tv.nomercy.player.core.plugin.PluginAdvisoryNotice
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
	internal val reportLog: ReportLog = ReportLog().also { log -> emitter.onAll(log::note) }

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
		if (key == CoreEvents.Fatal) bufferState = BufferState.IDLE
		emitter.emit(key, data)
	}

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

	/** Chooses from the offer of an item. A context without a player around it plays the url of an item. */
	internal var offers: OfferedSources? = null
	internal var nextSource: NextSource? = null

	/** Whether the source that plays is one the server makes for this item, whose playlist is open while it works. */
	public val playsRequestedSource: Boolean
		get() = offers?.held?.session?.playing is RequestableSource

	// Set while next() has a load in flight; claims an engine failure that carries a status.
	internal var loadFailureHandler: (suspend (tv.nomercy.player.core.ports.EngineFailure) -> Boolean)? = null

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
				}.takeIf { (it / MILLIS_PER_SECOND).isSafeSeek() } ?: 0L,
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

	private var loadingItem: PlaylistItem? = null

	// A title that never played fails without a pause.
	internal var playedItemId: String? = null
	internal var gaveUp: Int? = null
	internal var failedOpen: PlaylistItem? = null
	internal var pausedForFailure: Int? = null

	/** The item the engine works on: the one a load is opening, else the one it holds. */
	public val engineItem: PlaylistItem?
		get() = loadingItem ?: loadedItem

	/** Called when the engine holds another item, by a load or by a second engine that took over. */
	public var onItemLoaded: () -> Unit = {}

	internal fun refreshItem(item: PlaylistItem) {
		val list: PlayerMediaList<PlaylistItem> = queue
		if (list is MediaList) list.refresh(item) else list.replaceItem(item.id, item)
		if (loadedItemId == item.id) loadedItem = item
	}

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
	//
	// True after a stop: an engine keeps its last position, and the queue is empty.
	internal fun mediaIsStale(): Boolean {
		if (phase == PlayerPhase.STOPPED) return true
		val current: PlaylistItem? = queue.current()
		return loadedItemId != null && current != null && current.id != loadedItemId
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
		if (loadQuietly(item, opts)) announceReady()
	}

	// From the engine's load start until it has read the item.
	internal var isOpening: Boolean = false
	internal var isReadyOwed: Boolean = false

	internal fun announceReady() {
		if (isOpening) isReadyOwed = true else emit(CoreEvents.MediaReady, Unit)
	}

	// Loads run one at a time in call order; a call that a newer one replaced
	// is dropped when its turn comes, so the engine ends on the latest item.
	private var loadEpoch: Int = 0
	private var opening: Job? = null
	internal var halts: Int = 0

	internal fun endPlayback() {
		playState = PlayState.STOPPED
		halts++
		loadEpoch++
		loadingItem = null
		isReadyOwed = false
		isOpening = false
		loadFailureHandler = null
		failedOpen = null
		loadedItemId = null
		loadedItem = null
		opening?.cancel()
	}

	// How many loads were asked for so far; a changed count means someone loaded.
	internal val loadsRequested: Int get() = loadEpoch
	internal val loadTurn: Mutex = Mutex()

	// A beforeLoad listener dropped the last load.
	internal var isLoadRefused: Boolean = false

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
	private fun reportItemFailed(
		item: PlaylistItem,
		cause: Throwable,
		turn: LoadTurn,
	) {
		if (turn.number != loadEpoch || turn.kind == LoadKind.NEXT_SOURCE) return
		emitItemFailed(item, cause)
	}

	/** Emits itemFailed; a cause that is no PlayerError is wrapped as core:media/load-failed. */
	internal fun emitItemFailed(
		item: PlaylistItem,
		cause: Throwable,
	) {
		// The thrown load and the engine's own error can both name one failed load.
		val current = queue.current() ?: engineItem
		if (current == null || item.id == current.id) {
			if (gaveUp == loadsRequested) return
			gaveUp = loadsRequested
			bufferState = BufferState.IDLE
			if (item.id != playedItemId) {
				loadedItemId = null
				failedOpen = item
			}
		}
		val error: PlayerError =
			cause as? PlayerError ?: MediaFormatError(
				code = CoreErrorCodes.LOAD_FAILED,
				message = "${CoreErrorCodes.LOAD_FAILED}: ${cause.message ?: "The media failed to load."}",
				cause = cause,
				context = mapOf("id" to item.id),
			)
		if (item.id == playedItemId) stopSayingPlaying()
		emit(CoreEvents.ItemFailed, ItemFailed(item, error))
	}

	/** Null: a newer load came while the server was asked for a source. */
	private suspend fun sourceFor(
		item: PlaylistItem,
		opts: LoadOptions,
		turn: LoadTurn,
	): Pair<String, LoadOptions>? {
		val effective: LoadOptions = effectiveLoadOptions(item, opts)
		val offer: SourceOffer? = item.offer
		val offers: OfferedSources? = offers
		if (offers == null || offer == null) {
			offers?.leaveItem()
			return signedSource(item, item.url, effective)
		}
		return offers
			.startOf(item, offer, effective, turn)
			?.let { start -> signedSource(item, start.url, effective.startingWith(start)) }
	}

	/** What a later load of [item] will ask for. Null when that is not known before the load. */
	private fun prerollSourceFor(
		item: PlaylistItem,
		opts: LoadOptions,
	): Pair<String, LoadOptions>? {
		if ((auth as? ConfigAuthController)?.rewritesUrls == true) return null
		val effective: LoadOptions = effectiveLoadOptions(item, opts)
		val offer: SourceOffer =
			item.offer ?: return item.url.ifBlank { null }?.let { url -> signedNow(item, url, effective) }
		return offers
			?.versionOf(offer, effective.startSeconds, effective.preferredAudioLanguage)
			?.let { start -> signedNow(item, start.url, effective.startingWith(start)) }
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
		loadedItemId = item.id
		loadedItem = item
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
	internal suspend fun loadQuietly(
		item: PlaylistItem,
		opts: LoadOptions = LoadOptions(),
		kind: LoadKind = LoadKind.ITEM,
	): Boolean {
		val turn = LoadTurn(++loadEpoch, kind)
		offers?.stopAsking()
		return loadTurn.withLock {
			if (turn.number != loadEpoch) false else openSource(item, opts, turn)
		}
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

	private suspend fun acceptedLoad(
		item: PlaylistItem,
		opts: LoadOptions,
		turn: LoadTurn,
	): BeforeLoadPayload? {
		isLoadRefused = false
		val decision: BeforeDispatchResult<BeforeLoadPayload> =
			dispatchBefore(
				CoreEvents.BeforeLoad,
				BeforeLoadPayload(
					item = item,
					source = null,
					startAt = opts.startPositionMs.takeIf { it > 0L }?.let { it / MILLIS_PER_SECOND },
				),
			)
		if (turn.number != loadEpoch) return null
		if (!decision.prevented) return decision.data

		isLoadRefused = true
		val reason = decision.reason ?: PreventReason.ListenerPrevented
		emit(CoreEvents.LoadPrevented, LoadPreventedPayload(reason = reason))
		return null
	}

	private suspend fun loadNow(
		requested: PlaylistItem,
		opts: LoadOptions,
		turn: LoadTurn,
	): Boolean {
		val accepted: BeforeLoadPayload = acceptedLoad(requested, opts, turn) ?: return false
		val item: PlaylistItem = accepted.item

		failedOpen = null
		if (turn.kind == LoadKind.ITEM) playedItemId = null
		loadingItem = item
		val isStarted: Boolean =
			try {
				startEngine(item, startingAt(opts, accepted.startAt), turn)
			} finally {
				loadingItem = null
			}
		val obsolete: Boolean = gaveUp == turn.number || turn.number != loadEpoch
		if (!isStarted || obsolete) return false

		loadedItemId = item.id
		loadedItem = item
		itemEndingSoonEmitted = false
		if (turn.kind == LoadKind.ITEM) offers?.loaded()
		onItemLoaded()
		return true
	}

	// Every way an item can fail to start is announced here, once. False: a newer load came.
	private suspend fun startEngine(
		item: PlaylistItem,
		opts: LoadOptions,
		turn: LoadTurn,
	): Boolean {
		val engine: MediaBackend
		val source: Pair<String, LoadOptions>
		try {
			engine = engineFor(item)
			source = sourceFor(item, opts, turn) ?: return false
		} catch (cause: CancellationException) {
			throw cause
		} catch (
			@Suppress("TooGenericExceptionCaught") cause: Throwable,
		) {
			reportItemFailed(item, cause, turn)
			throw cause
		}
		return loadOnEngine(engine, source, WantedItem(item, opts, turn))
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
		val effective: LoadOptions = effectiveLoadOptions(wanted.item, wanted.opts)
		try {
			return offers
				?.startAfterFailed(opened, wanted.turn, atSeconds)
				?.let { start -> signedSource(wanted.item, start.url, effective.startingWith(start)) }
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
			engine.load(url, source.second)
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
}

internal val PlayerContext.isLoadOpenWithoutSource: Boolean get() = loadedItemId == null && loadTurn.isLocked

internal fun PlayerContext.rememberAudioLanguage(language: String) {
	chosenAudioLanguage = language.takeUnless { it.isBlank() || it.equals("und", ignoreCase = true) }
}

// Queues behind every load asked for so far.
internal suspend fun PlayerContext.awaitOpenLoad() {
	while (isLoadOpenWithoutSource) loadTurn.withLock {}
}
