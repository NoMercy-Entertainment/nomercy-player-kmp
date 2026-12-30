// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.music

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import tv.nomercy.player.core.InternalPlayerApi
import tv.nomercy.player.core.controllers.ComposedPlayer
import tv.nomercy.player.core.controllers.PlayerContext
import tv.nomercy.player.core.controllers.routeThrough
import tv.nomercy.player.core.device.BitPerfectState
import tv.nomercy.player.core.errors.CoreErrorCodes
import tv.nomercy.player.core.errors.mediaFormatError
import tv.nomercy.player.core.errors.stateError
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.ItemChange
import tv.nomercy.player.core.events.PlaySource
import tv.nomercy.player.core.events.Subscription
import tv.nomercy.player.core.events.TransitionCancelledPayload
import tv.nomercy.player.core.events.TransitionCompletePayload
import tv.nomercy.player.core.events.TransitionStartPayload
import tv.nomercy.player.core.media.PlaylistItem
import tv.nomercy.player.core.player.ActionOptions
import tv.nomercy.player.core.player.ActionSource
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.player.PlayerPhase
import tv.nomercy.player.core.plugin.Plugin
import tv.nomercy.player.core.plugins.cast.CastBackend
import tv.nomercy.player.core.ports.ALWAYS_MIXED
import tv.nomercy.player.core.ports.AudioBackend
import tv.nomercy.player.core.ports.BackendState
import tv.nomercy.player.core.ports.CrossfadeCurve
import tv.nomercy.player.core.ports.CrossfadeTransitionStrategy
import tv.nomercy.player.core.ports.Fetcher
import tv.nomercy.player.core.ports.LoadOptions
import tv.nomercy.player.core.ports.MediaBackend
import tv.nomercy.player.core.ports.Platform
import tv.nomercy.player.core.ports.SimilaritySource
import tv.nomercy.player.core.ports.Storage
import tv.nomercy.player.core.ports.StreamFactory
import tv.nomercy.player.core.ports.TransitionBackend
import tv.nomercy.player.core.ports.TransitionStrategy
import tv.nomercy.player.core.ports.UnconfiguredPlatform
import tv.nomercy.player.music.queue.SimilarityQuery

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
@Suppress("TooManyFunctions")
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
	// Null keeps the platform's own store.
	storage: Storage? = null,
	// How the player reads a file that is not the music itself.
	fetcher: Fetcher? = null,
	// The app's monitors. A device host in here goes before the engine's own.
	platform: Platform = UnconfiguredPlatform,
) : ComposedPlayer(
		backend,
		storage = storage,
		fetcher = fetcher,
		platform = platform,
		scope = scope,
		playerId = id,
	) {
	// An audio backend is both, so a caller with one says so once.
	public constructor(
		audio: AudioBackend,
		id: String = "nmmusic",
		storage: Storage? = null,
		fetcher: Fetcher? = null,
		platform: Platform = UnconfiguredPlatform,
	) : this(audio, audio, id = id, storage = storage, fetcher = fetcher, platform = platform)

	public constructor(backendFactory: () -> AudioBackend) : this(audio = backendFactory())

	init {
		// Unconditional, unlike the factory's own [register] — a player this
		// class never registered simply is not in [live], and forgetting an
		// id that was never added is a no-op. What forget() closes is the
		// other half: a factory-built player that WAS registered used to have
		// no call site that ever removed it, so it, and everything reachable
		// from it, stayed retained in [live] for the process's whole life.
		// Mirrors NMVideoPlayer's own CoreEvents.Dispose -> unregister wiring.
		on(CoreEvents.Dispose) {
			forget(playerId)
			// A fade still running would keep the second slot playing after the player is gone.
			cancelCrossfade()
		}
		on(CoreEvents.BackendWaiting) { if (!soundGoesOn()) emit(MusicEvents.Waiting, Unit) }
		on(CoreEvents.BackendStalled) { if (!soundGoesOn()) emit(MusicEvents.Stalled, Unit) }

		// A pause reaches one engine, so the fade may not go on in the other.
		on(CoreEvents.Pause) {
			if (transitioning) {
				cancelCrossfade()
				// A hub frame already moved the cursor: the next play loads the track it names.
				if (context.mediaMovedOn()) context.loadedItemId = null
			}
		}

		// A seek goes back into the track that is fading out. A hub's position correction does not,
		// and neither does a seek once the cursor is on the track that is fading in.
		on(CoreEvents.Seek) { seek ->
			if (seek.source != ActionSource.REMOTE && !context.mediaMovedOn()) dropFade()
		}

		// Any load or stop makes the prepared track the answer to an old question.
		on(CoreEvents.BeforeLoad) { dropPrepared() }
		on(CoreEvents.Stop) { dropPrepared() }
	}

	/** The engine of this device. While a cast runs, [backend] answers with the remote one. */
	private val localEngine: MediaBackend? = backend

	/** Asks for music that reaches the output unmixed, now and after each transition. On from the start. */
	public open fun bitPerfect(wished: Boolean) {
		localEngine?.bitPerfect(wished)
	}

	/** Whether that happens now, or what keeps it from happening. The wish alone is no proof. */
	public open val bitPerfectState: StateFlow<BitPerfectState> get() = localEngine?.bitPerfectState ?: ALWAYS_MIXED

	private fun PlayerContext.mediaMovedOn(): Boolean = queue.current()?.id != loadedItemId

	// A user move or a stop ends a running fade first: the load would otherwise run under it.
	override suspend fun next(opts: ActionOptions) {
		dropFade()
		super.next(opts)
	}

	override suspend fun previous(opts: ActionOptions) {
		dropFade()
		super.previous(opts)
	}

	override suspend fun stop(opts: ActionOptions) {
		dropFade()
		super.stop(opts)
	}

	override suspend fun item(
		id: String,
		autoplay: Boolean,
	) {
		dropFade()
		super.item(id, autoplay)
	}

	override suspend fun item(
		id: String,
		opts: LoadOptions,
	) {
		dropFade()
		super.item(id, opts)
	}

	// The other playItem forms end in this one.
	override suspend fun playItem(
		id: String,
		opts: LoadOptions,
	) {
		dropFade()
		super.playItem(id, opts)
	}

	private fun dropFade() {
		if (transitioning) cancelCrossfade()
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

	// Configured rather than exposed as a getter and setter, matching the web,
	// where it lives in crossfadeDefaults. Zero means off.
	public open fun configureCrossfade(seconds: Double) {
		crossfadeSeconds = seconds.coerceAtLeast(0.0)
	}

	private var transitioning: Boolean = false

	private fun casting(): Boolean = (backend() as? CastBackend)?.casting() == true

	// What waits in the second slot for a start without a fade. A failed load stays here,
	// not loaded, so one track is tried once.
	private var prepared: PreparedTrack? = null

	// crossfadeToSource() holds the second slot from its load to the end of its fade.
	private var sourcePlanned: Boolean = false

	override suspend fun load(
		item: PlaylistItem,
		opts: LoadOptions,
	) {
		if (opts.slot == "next" && transitions?.supportsCrossfade() == true) return prepareNext(item)
		super.load(item, opts)
	}

	/** Loads [next] into the second slot, silent and paused; null empties the slot. */
	internal suspend fun prepareNext(next: PlaylistItem?) {
		if (slotIsTaken() || next?.id == prepared?.item?.id) return
		dropPrepared()
		val engine: TransitionBackend? = transitions
		if (next == null || engine == null) return
		val url: String = context.secondaryUrl(next) ?: return
		if (!casting() && engine.supportsCrossfade()) loadPrepared(engine, PreparedTrack(next, url))
	}

	// Inside a song the file only changes when it may not play on, and never over a fade.
	override fun movesOnDeviceChange(isRefused: Boolean): Boolean = isRefused && !transitioning

	// Between two songs is always a good moment: the next one is chosen again for the device as it is now.
	override suspend fun onDeviceChanged() {
		val track: PreparedTrack = prepared ?: return
		if (slotIsTaken() || context.secondaryUrl(track.item) == track.url) return
		dropPrepared()
		prepareNext(track.item)
	}

	// A cursor off the loaded track means a change is under way: the slot is its to use.
	// In a fade or a gapless change the other track may carry the sound.
	private fun soundGoesOn(): Boolean = (transitioning || sourcePlanned) && (transitions?.secondaryGain() ?: 0f) > 0f

	private fun slotIsTaken(): Boolean = transitioning || sourcePlanned || context.mediaMovedOn()

	private suspend fun loadPrepared(
		engine: TransitionBackend,
		track: PreparedTrack,
	) {
		prepared = track
		loadAuthorized(engine, track.url)
		track.loaded = true
		// Dropped while it loaded: nothing else releases what arrived late.
		val unclaimed: Boolean = prepared == null && !transitioning && !sourcePlanned
		if (unclaimed) engine.disposeSecondary()
	}

	/** Whether [id] waits in the second slot and would sound at once. */
	internal fun isPrepared(id: String): Boolean {
		val track: PreparedTrack = prepared ?: return false
		return track.item.id == id && track.loaded && !casting() && transitions?.secondaryReady() == true
	}

	internal fun dropPrepared() {
		if (prepared == null) return
		prepared = null
		transitions?.disposeSecondary()
	}

	/** What became of a start from the second slot. */
	internal enum class PreparedStart {
		/** The item does not wait there: load it. */
		MISSING,

		STARTED,

		/** The item is already starting, or a newer action ended the start. */
		SUPERSEDED,
	}

	// The prepared track the engine is starting right now; read only while transitioning.
	private var startingId: String? = null

	internal fun isStartingPrepared(): Boolean = transitioning && startingId != null

	/** Starts the prepared [item] where a load would have. */
	internal suspend fun playPrepared(
		item: PlaylistItem,
		index: Int,
		opts: ActionOptions,
	): PreparedStart {
		val engine: TransitionBackend? = transitions
		if (engine == null || !isPrepared(item.id)) {
			val startsAlready: Boolean = isStartingPrepared() && startingId == item.id
			return if (startsAlready) PreparedStart.SUPERSEDED else PreparedStart.MISSING
		}
		if (!swapIn(engine, item.id)) return PreparedStart.SUPERSEDED

		backend()?.playbackRate(context.playbackRate)
		follow(item, index)
		// The engine reported this length while nobody listened to the second slot.
		if (context.internalDuration > 0.0) emit(CoreEvents.Duration, context.internalDuration)
		emit(CoreEvents.MediaReady, Unit)
		playSwappedIn(opts)
		return PreparedStart.STARTED
	}

	// Holds the slot as a fade does, so whatever ends a fade ends this; false when something did.
	private suspend fun swapIn(
		engine: TransitionBackend,
		id: String,
	): Boolean {
		prepared = null
		startingId = id
		transitioning = true
		val generation: Int = ++crossfadeGeneration
		try {
			engine.crossfade(0, CrossfadeCurve.EQUAL_POWER)
			return generation == crossfadeGeneration
		} finally {
			if (generation == crossfadeGeneration) {
				transitioning = false
				startingId = null
			}
		}
	}

	private fun engineLength(): Double = backend()?.duration()?.takeIf { it.isFinite() && it > 0.0 } ?: 0.0

	// The swap already started the engine: a refused play has to silence it, and an engine
	// that plays reports no second start.
	private suspend fun playSwappedIn(opts: ActionOptions) {
		var refused = false
		val refusal: Subscription = on(CoreEvents.PlayPrevented) { refused = true }
		try {
			play(opts)
		} finally {
			refusal.dispose()
		}
		if (refused) {
			silenceRefused()
		} else if (context.phase == PlayerPhase.STARTING && backend()?.state() == BackendState.PLAYING) {
			context.transitionPhase(PlayerPhase.PLAYING)
			emit(CoreEvents.Playing, Unit)
		}
	}

	// Fades from what is playing into [next] and reports what happened.
	//
	// Returns true when the crossfade ran. A refusal is not a failure — it means
	// something knew better — so the caller gets false and plays the next track
	// the ordinary way.
	public open suspend fun crossfadeTo(
		next: PlaylistItem,
		seconds: Double? = null,
	): Boolean {
		val curve = options().crossfadeDefaults?.curve ?: CrossfadeCurve.EQUAL_POWER
		return crossfadeTo(next, CrossfadeOptions(duration = seconds, curve = curve))
	}

	@Suppress("LongMethod")
	public open suspend fun crossfadeTo(
		next: PlaylistItem,
		opts: CrossfadeOptions,
	): Boolean {
		val seconds: Double? = opts.duration
		// Refused rather than queued. By the time a running crossfade finishes,
		// a second request is about a track that is no longer the one coming up.
		// A receiver plays one stream: no local crossfade while casting.
		val early: String? =
			when {
				transitioning -> ALREADY_TRANSITIONING
				casting() -> CASTING
				else -> null
			}
		if (early != null) return refuse(early)

		rejectWhatCannotBeCrossfaded(context, transitions, next)
		dropPrepared()
		transitioning = true
		startingId = null
		val generation: Int = ++crossfadeGeneration
		try {
			val outcome =
				dispatchBefore(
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
			val refusal: String? =
				when {
					outcome.prevented -> outcome.reason
					resolved.duration <= 0.0 -> "zero-duration"
					engine == null -> "no-transition-backend"
					else -> null
				}
			if (engine == null || refusal != null) return refuse(refusal, outcome.cause)
			return runCrossfade(engine, resolved, opts, generation)
		} finally {
			// In a finally because an engine that throws mid-fade would
			// otherwise leave this player believing it is still transitioning,
			// and every crossfade after it would be refused for the rest of the
			// session. A canceled call leaves the flag to the fade that came after it.
			if (generation == crossfadeGeneration) transitioning = false
		}
	}

	// False when cancelCrossfade() ran while this waited: the secondary is gone, nothing moved.
	private suspend fun runCrossfade(
		engine: TransitionBackend,
		fade: Crossfade,
		opts: CrossfadeOptions,
		generation: Int,
	): Boolean {
		// Announced once the second slot holds the track: a load that fails must not have told the hub.
		loadAuthorized(engine, urlToFadeTo(context, fade.to))
		if (generation == crossfadeGeneration) engine.primeSecondary(opts.positionMs)
		if (generation != crossfadeGeneration) return false
		emit(MusicEvents.CrossfadeStart, fade)
		if (generation != crossfadeGeneration) return false
		return overlap.run(fade) {
			if (generation == crossfadeGeneration) engine.fadeFor(fade.duration, opts)
			generation == crossfadeGeneration
		}
	}

	private val overlap = TrackOverlap(this)
	private var crossfadeGeneration: Int = 0

	/** Fades to [url], a non-item file: the cursor stays; [SOURCE_LATE] when not ready by [CrossfadeOptions.at]. */
	public open suspend fun crossfadeToSource(
		url: String,
		opts: CrossfadeOptions,
	) {
		val engine: TransitionBackend =
			transitions
				?: throw stateError(
					CoreErrorCodes.CROSSFADE_UNSUPPORTED,
					"crossfadeToSource() needs a transition backend.",
				)
		val generation: Int = ++crossfadeGeneration
		transitioning = false
		dropPrepared()
		sourcePlanned = true
		try {
			mountSource(engine, url, opts, generation)
		} finally {
			if (generation == crossfadeGeneration) sourcePlanned = false
		}
	}

	private suspend fun mountSource(
		engine: TransitionBackend,
		url: String,
		opts: CrossfadeOptions,
		generation: Int,
	) {
		loadAuthorized(engine, url)
		engine.primeSecondary(opts.positionMs)
		if (generation != crossfadeGeneration) return

		opts.at?.let { engine.checkFadeStart(it) }
		engine.fadeFor(opts.duration ?: crossfadeSeconds, opts)
		if (generation != crossfadeGeneration) return

		// An id no item has: every position and the end of the file read as stale.
		context.loadedItemId = SOURCE_MOUNT_ID
	}

	/** Drops a planned or running crossfade: the secondary is released and the cursor stays. */
	public open fun cancelCrossfade() {
		crossfadeGeneration += 1
		transitioning = false
		sourcePlanned = false
		prepared = null
		transitions?.disposeSecondary()
		overlap.cancel()
	}

	/** The clock [CrossfadeOptions.at] is read on, in seconds; null when the engine cannot plan a start. */
	public open fun audioClock(): Double? = transitions?.audioClock()

	// A crossfade into an item already on the engine: the cursor follows without a reload.
	internal fun adoptCrossfaded(
		item: PlaylistItem,
		index: Int? = null,
	) {
		val before: Int = context.queue.currentIndex()
		follow(item, index)
		val stayed: Boolean = context.queue.currentIndex() == before && context.queue.current()?.id == item.id
		if (stayed) emit(CoreEvents.Item, ItemChange(item, before))
		playOnAfterFade()
	}

	// The queue announces a cursor that moves. The clock is the new engine's before anyone reads it.
	private fun follow(
		item: PlaylistItem,
		index: Int?,
	) {
		context.itemSwappedIn(item)
		context.internalCurrentTime = backend()?.currentTime() ?: 0.0
		context.internalDuration = engineLength()

		val queue: List<PlaylistItem> = context.queue.get()
		when {
			index != null && queue.getOrNull(index)?.id == item.id -> context.queue.setCurrent(index)
			context.queue.current()?.id != item.id -> context.queue.setCurrent(item.id)
		}
	}

	// The old track can reach its end inside the fade. The one that faded in plays on, and says so:
	// without it the system session stays on "stopped".
	private fun playOnAfterFade() {
		if (context.phase != PlayerPhase.ENDED) return
		context.playState = PlayState.PLAYING
		context.transitionPhase(PlayerPhase.PLAYING)
		emit(CoreEvents.Play, PlaySource(ActionSource.BACKEND_SETTLE))
	}

	private fun refuse(
		reason: String?,
		cause: Throwable? = null,
	): Boolean {
		emit(MusicEvents.CrossfadePrevented, CrossfadePrevented(reason, cause))
		return false
	}

	// Puts a backend in front of the current one and returns the undo; the cast sender's seam (web `_wrapBackend`).
	internal fun wrapBackend(wrap: (MediaBackend) -> MediaBackend): () -> Unit {
		val inner: MediaBackend = backend() ?: return {}
		return routeThrough(inner, wrap(inner))
	}

	@InternalPlayerApi
	public open fun announceBackend(kind: String) {
		emit(MusicEvents.BackendChanged, AudioBackendChange(kind))
	}

	private var similarityEngine: SimilaritySource<PlaylistItem>? = null

	@Deprecated("Supply similarityEngine in PlayerConfig")
	public suspend fun setup(
		config: PlayerConfig,
		subsystems: MusicSubsystems,
	): NMMusicPlayer {
		similarityEngine = subsystems.similarityEngine
		return setup(config)
	}

	// Overridden so a chain that starts on a music player stays one.
	override suspend fun <O : Any> addPlugin(
		plugin: Plugin<O>,
		opts: O?,
	): NMMusicPlayer {
		super.addPlugin(plugin, opts)
		return this
	}

	override fun registerStream(
		factory: StreamFactory,
		atLowestPriority: Boolean,
	): NMMusicPlayer {
		super.registerStream(factory, atLowestPriority)
		return this
	}

	override fun unregisterStream(id: String): NMMusicPlayer {
		super.unregisterStream(id)
		return this
	}

	/** Tracks like the one that plays. Empty without an engine or an item. */
	public suspend fun similar(options: SimilarityQuery = SimilarityQuery()): List<PlaylistItem> =
		item()
			?.let { seed ->
				similarityEngine?.findSimilar(seed, options.limit, options.excludeIds, options.minScore)
			}.orEmpty()

	// Music defaults, applied where the caller left a gap.
	//
	// A music player that crossfades out of the box is what everyone expects,
	// and a video player that did would be wrong — which is exactly why the
	// default lives here rather than in core.
	//
	// Only where absent. A consumer who configured three seconds asked for three
	// seconds, and a library that overwrote it at setup would be answering a
	// question nobody asked.
	override suspend fun setup(config: PlayerConfig): NMMusicPlayer {
		similarityEngine = config.similarityEngine ?: similarityEngine
		super.setup(config)
		if (crossfadeSeconds <= 0.0) crossfadeSeconds = config.crossfadeDefaults?.duration ?: config.crossfadeTailSeconds
		if (!transitionChosen) super.setTransitionStrategy(config.musicTransition())
		return this
	}

	// Overridden only to remember that the choice was made. A consumer who picks
	// gapless has picked something, and setup must not read that as a gap.
	override fun setTransitionStrategy(strategy: TransitionStrategy) {
		transitionChosen = true
		super.setTransitionStrategy(strategy)
	}

	public companion object {
		/** Error code of [crossfadeToSource] when the file was not ready by the planned start. */
		public const val SOURCE_LATE: String = CoreErrorCodes.SOURCE_LATE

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

internal const val MILLIS_PER_SECOND = 1000.0

private const val ALREADY_TRANSITIONING = "already-transitioning"

private const val CASTING = "casting"

private const val SOURCE_MOUNT_ID = "nm:source"

private fun PlayerConfig.musicTransition(): TransitionStrategy =
	CrossfadeTransitionStrategy(
		leadSeconds = crossfadeLeadSeconds,
		tailSeconds = crossfadeTailSeconds,
		curve = crossfadeDefaults?.curve ?: CrossfadeCurve.EQUAL_POWER,
	)

private fun TransitionBackend.checkFadeStart(at: Double) {
	val clock = audioClock()
	if (clock != null && clock <= at) return
	disposeSecondary()
	throw stateError(
		NMMusicPlayer.SOURCE_LATE,
		"crossfadeToSource(): the source was not ready by the planned start.",
		mapOf("at" to at, "clock" to clock),
	)
}

private suspend fun TransitionBackend.fadeFor(
	seconds: Double,
	options: CrossfadeOptions,
) {
	val durationMs = (seconds * MILLIS_PER_SECOND).toLong()
	if (options.at == null) crossfade(durationMs, options.curve) else crossfade(durationMs, options.curve, options.at)
}

// The session follows the audible track before the queue commits the handoff.
private class TrackOverlap(
	private val player: NMMusicPlayer,
) {
	private var active: Crossfade? = null

	suspend fun run(
		fade: Crossfade,
		play: suspend () -> Boolean,
	): Boolean {
		active = fade
		try {
			fade.from?.let { player.emit(CoreEvents.TransitionStart, TransitionStartPayload(it, fade.to)) }
			if (!play()) return false
			active = null
			fade.from?.let { player.emit(CoreEvents.TransitionComplete, TransitionCompletePayload(it, fade.to)) }
			player.emit(MusicEvents.CrossfadeComplete, CrossfadeComplete(fade.to))
			return true
		} finally {
			if (active === fade) cancel()
		}
	}

	fun cancel() {
		val fade = active ?: return
		active = null
		if (fade.from != null) player.emit(CoreEvents.TransitionCancelled, TransitionCancelledPayload("crossfade-canceled"))
	}
}

// Not through pause(): a passive Connect role refuses that, and two devices would sound.
private fun NMMusicPlayer.silenceRefused() {
	if (context.playState != PlayState.PAUSED) {
		context.playState = PlayState.PAUSED
		context.transitionPhase(PlayerPhase.PAUSED)
		emit(CoreEvents.Pause, PlaySource(ActionSource.BACKEND_SETTLE))
	}
	backend()?.pause()
}

private suspend fun NMMusicPlayer.loadAuthorized(
	engine: TransitionBackend,
	url: String,
) {
	val media = resolveUrl(url).href
	val auth = auth()
	val resolved: String = auth?.resolveUrl(media) ?: media
	val headers: Map<String, String> = auth?.mediaHeaders(resolved).orEmpty()
	if (headers.isEmpty()) engine.loadSecondary(resolved) else engine.loadSecondary(resolved, headers)
}

// The two ways this is not a refusal at all: programming errors the web raises. Every other way a
// crossfade declines stays a refusal.
private fun rejectWhatCannotBeCrossfaded(
	context: PlayerContext,
	engine: TransitionBackend?,
	next: PlaylistItem,
) {
	urlToFadeTo(context, next)

	if (engine == null || engine.supportsCrossfade()) return
	throw stateError(
		CoreErrorCodes.CROSSFADE_UNSUPPORTED,
		"crossfadeTo() requires a backend with dual-playback support — " +
			"the active backend returned supportsCrossfade() == false.",
	)
}

private fun urlToFadeTo(
	context: PlayerContext,
	next: PlaylistItem,
): String =
	context.secondaryUrl(next) ?: throw mediaFormatError(
		CoreErrorCodes.MISSING_URL,
		"crossfadeTo(item) requires item.url, or an offer with a version that plays here.",
		mapOf("id" to next.id),
	)

private class PreparedTrack(
	val item: PlaylistItem,
	val url: String,
) {
	var loaded: Boolean = false
}
