// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import tv.nomercy.player.core.device.MeasuredFailure
import tv.nomercy.player.core.device.Part
import tv.nomercy.player.core.device.PlaybackProof
import tv.nomercy.player.core.device.ReasonCode
import tv.nomercy.player.core.device.SourceChosen
import tv.nomercy.player.core.device.SourceEvents
import tv.nomercy.player.core.device.SourceSwitched
import tv.nomercy.player.core.errors.CoreErrorCodes
import tv.nomercy.player.core.errors.ErrorCode
import tv.nomercy.player.core.errors.ErrorScope
import tv.nomercy.player.core.errors.Severity
import tv.nomercy.player.core.events.AudioTrackPayload
import tv.nomercy.player.core.events.BackendErrorPayload
import tv.nomercy.player.core.events.BackendLoadedPayload
import tv.nomercy.player.core.events.BackendLoadingPayload
import tv.nomercy.player.core.events.BackendStalledPayload
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.EventKey
import tv.nomercy.player.core.events.PlaySource
import tv.nomercy.player.core.events.PlayerErrorEvent
import tv.nomercy.player.core.events.SubtitlePayload
import tv.nomercy.player.core.events.SubtitlesPayload
import tv.nomercy.player.core.events.TimeUpdate
import tv.nomercy.player.core.player.ActionSource
import tv.nomercy.player.core.player.BufferState
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.core.player.PlayerPhase
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.core.ports.Clock
import tv.nomercy.player.core.ports.Damage
import tv.nomercy.player.core.ports.EngineFailure
import tv.nomercy.player.core.ports.MediaBackend
import tv.nomercy.player.core.ports.ScreenChangeWait
import tv.nomercy.player.core.ports.SkippedPiece
import tv.nomercy.player.core.ports.SubtitleTrack
import tv.nomercy.player.core.ports.VideoBackend
import tv.nomercy.player.core.ports.VideoSize
import tv.nomercy.player.core.ports.defaultClock
import tv.nomercy.player.core.ports.factsContext
import tv.nomercy.player.core.ports.streamError

private const val PERCENT = 100.0

private const val UNKNOWN_ENGINE = "unknown"

private val VIDEO_SIZE_MOMENTS: List<String> =
	listOf(
		CanonicalBackendEvent.VIDEO_SIZE,
		CanonicalBackendEvent.CAN_PLAY,
		CanonicalBackendEvent.FIRST_FRAME_RENDERED,
		CanonicalBackendEvent.PLAYING,
	)

// What the engine says, turned into what the player says.
//
// The controllers drive the engine; nothing was listening to it come back. That
// is the difference between `play` and `playing`: one is the action, the other
// is the engine confirming it actually started, and only the engine knows when.
// Without this bridge a chrome bound to `playing` shows a spinner forever while
// audio comes out of the speakers.
//
// Found by running the shared conformance scenarios against the native player:
// transport/play observed [beforePlay, phase, play] and stopped there.
// One listener per engine event, and the engine has this many. Splitting by
// count rather than by concern would put two halves of the same bridge in two
// files and leave a reader hunting which one owns `pause`.
@Suppress("TooManyFunctions")
public class BackendBridge(
	private val ctx: PlayerContext,
	// Both nullable-by-default so a fixture can build a bridge without either.
	// Without a scope there is nothing to schedule a retry on, and the bridge
	// then behaves exactly as it did before recovery existed: every failure is
	// the last word.
	private val scope: CoroutineScope? = null,
	private val clock: Clock = defaultClock(),
) {
	private val recovery: FailureRecovery = FailureRecovery(ctx, scope, clock)

	private val stallWatch: StallWatch? = scope?.let { StallWatch(ctx, it, ::announceFailure, ::announceStalled) }

	// The player's own subtitles(), so a subclass that adds sidecars sends its full list.
	internal var subtitleList: (() -> List<SubtitleTrack>)? = null

	// Told each engine that takes over, so the player listens to the device host of that one.
	internal var onAttached: ((MediaBackend) -> Unit)? = null

	private val handlers: MutableList<Pair<String, (Any?) -> Unit>> = mutableListOf()

	private val start: StartAnnouncer = StartAnnouncer(ctx)

	private val pictureSize: MutableStateFlow<VideoSize?> = MutableStateFlow(null)

	/** The size of the current item's picture. Null until the engine knows it. */
	public val videoSize: StateFlow<VideoSize?> = pictureSize.asStateFlow()

	internal fun forgetVideoSize() {
		pictureSize.value = null
	}

	// Read again when an item starts: two items of one size are no change to an engine.
	// An engine that answers nothing for a moment keeps the size it gave this item.
	private fun attachVideoSize(backend: MediaBackend) {
		val video = backend as? VideoBackend ?: return
		listen(backend, CanonicalBackendEvent.LOAD_START) { forgetVideoSize() }
		VIDEO_SIZE_MOMENTS.forEach { moment ->
			listen(backend, moment) { video.videoSize()?.let { size -> pictureSize.value = size } }
		}
	}

	/** The connection returned. Handed on to recovery, which owns the reload. */
	public fun onNetworkRestored() {
		recovery.networkRestored()
	}

	@Suppress("LongMethod")
	public fun attach(backend: MediaBackend) {
		onAttached?.invoke(backend)
		attachTrackSelections(backend)
		attachVideoSize(backend)
		// An engine that learns its length late says so here.
		listen(backend, CanonicalBackendEvent.DURATION_CHANGE) {
			val duration: Double = backend.duration()
			if (duration.isALength() && duration != ctx.internalDuration) {
				ctx.internalDuration = duration
				ctx.emit(CoreEvents.Duration, duration)
			}
			if (duration.isALength()) start.engineOpened()
		}

		listen(backend, CanonicalBackendEvent.LOADED_METADATA) {
			announceLoaded(backend)
			val duration: Double = backend.duration()
			if (duration.isALength()) {
				ctx.internalDuration = duration
				ctx.emit(CoreEvents.Duration, duration)
				start.engineOpened()
			}
		}

		// A live stream has no length to wait for.
		listen(backend, CanonicalBackendEvent.LIVE) { start.engineOpened() }

		attachTransport(backend)
		attachStreamFailures(backend)
		attachStallWatch(backend)

		listen(backend, CanonicalBackendEvent.LOAD_START) {
			ctx.bufferState = BufferState.LOADING
			// A new item has its own first frame.
			start.newItem()
			announcedCanPlay = false
			// Nothing comes out while a source loads, so a state still saying
			// playing is a state that is lying. A toggle bound to it spent the
			// viewer's first press pausing a silent player.
			announcePause()
			ctx.emit(
				CoreEvents.BackendLoading,
				BackendLoadingPayload(
					url =
						ctx.queue
							.current()
							?.url
							.orEmpty(),
					kind = BACKEND_KIND,
				),
			)
		}

		listen(backend, CanonicalBackendEvent.ENDED) {
			if (!finishAtGap(backend, ended = true)) {
				ctx.transitionPhase(PlayerPhase.ENDED)
				if (ctx.playState == PlayState.PLAYING) ctx.playState = PlayState.PAUSED
				ctx.emit(CoreEvents.Ended, Unit)
			}
		}

		attachPositionUpdates(backend)
		attachAdaptationTelemetry(backend)
	}

	private fun attachSoundSelection(backend: MediaBackend) {
		listen(backend, CanonicalBackendEvent.AUDIO_SELECTION_APPLIED) {
			val selected = backend.audioTrack()
			val tracks = (backend as? VideoBackend)?.audioTracks() ?: listOfNotNull(selected)
			val index = selected?.let { tracks.indexOf(it).takeIf { at -> at >= 0 }?.toDouble() }
			ctx.emit(CoreEvents.AudioTrack, AudioTrackPayload(index))
		}
	}

	private fun attachTrackSelections(backend: MediaBackend) {
		attachSoundSelection(backend)
		val video = backend as? VideoBackend ?: return
		listen(backend, CanonicalBackendEvent.SUBTITLE_TRACKS) {
			ctx.emit(CoreEvents.Subtitles, SubtitlesPayload((subtitleList?.invoke() ?: video.subtitleTracks())))
		}
		listen(backend, CanonicalBackendEvent.SUBTITLE_SELECTION_APPLIED) {
			val selected = video.subtitleTrack()
			val index =
				selected?.let {
					video
						.subtitleTracks()
						.indexOf(it)
						.takeIf { at -> at >= 0 }
						?.toDouble()
				}
			ctx.emit(CoreEvents.Subtitle, SubtitlePayload(index))
		}
	}

	// What the adaptive pipeline did, forwarded rather than interpreted.
	//
	// The payloads cross unchanged: an engine that knows a fragment's url and
	// duration knows them better than anything here could reconstruct, and a
	// bridge that rebuilt them would be a second, worse source of the same fact.
	// A malformed payload is dropped rather than guessed at — a fragment event
	// with no fragment tells a consumer nothing, and inventing an empty url
	// would put a lie in a support log.
	private fun attachAdaptationTelemetry(backend: MediaBackend) {
		forward(backend, CanonicalBackendEvent.MANIFEST_LOADED, CoreEvents.StreamManifestLoaded)
		forward(backend, CanonicalBackendEvent.FRAGMENT_LOADED, CoreEvents.StreamFragmentLoaded)
		forward(backend, CanonicalBackendEvent.LEVEL_CONSIDERED, CoreEvents.StreamLevelConsidered)
		forward(backend, CanonicalBackendEvent.LEVEL_SWITCHED, CoreEvents.StreamLevelSwitched)
		forward(backend, CanonicalBackendEvent.ADAPTIVE_LEVEL_SWITCHED, CoreEvents.LevelSwitched)
		forward(backend, CanonicalBackendEvent.SOURCE_REFUSED, SourceEvents.Refused)
		listen(backend, CanonicalBackendEvent.SOURCE_SWITCHED) { payload ->
			(payload as? SourceSwitched)?.let { move ->
				ctx.emit(SourceEvents.Switched, move.copy(fileId = ctx.offers?.held?.fileIdOf(move.to)))
			}
		}
		listen(backend, CanonicalBackendEvent.SOURCE_CHOSEN) { payload ->
			(payload as? SourceChosen)?.let { chosen -> ctx.offers?.tell(chosen) ?: ctx.emit(SourceEvents.Chosen, chosen) }
		}
		listen(backend, CanonicalBackendEvent.SOURCE_MEASURED) { payload ->
			(payload as? MeasuredFailure)?.let { failure -> ctx.nextSource?.measured(failure) }
		}
		listen(backend, CanonicalBackendEvent.SOURCE_PLAYED) { payload ->
			(payload as? PlaybackProof)?.let { proof -> ctx.nextSource?.played(proof) }
		}
		listen(backend, CanonicalBackendEvent.SOURCE_DAMAGED) { payload -> tellDamage(backend, payload as? Damage) }
		listen(backend, CanonicalBackendEvent.SOURCE_PIECE_LOST) { payload ->
			if (payload is EngineFailure) {
				announceFailure(backend, payload)
			} else {
				val piece = payload as? SkippedPiece
				if (piece?.isLast == true) recovery.tail.remember(null, isLast = true)
				if (payload is Double) recovery.tail.remember(null)
				tellPieceLost(backend, piece?.atSeconds ?: payload as? Double)
			}
		}
	}

	private fun tellDamage(
		backend: MediaBackend,
		damage: Damage?,
	) {
		if (damage == null) return
		val what =
			when (damage.part) {
				Part.SOUND_DECODER -> "sound"
				Part.VIDEO_DECODER -> "picture"
				else -> "media"
			}
		val message = "part of the $what is damaged at ${damage.atSeconds} s, playback goes on"
		tellWarning(backend, EngineNews(CoreErrorCodes.DECODE_SKIP, message, ReasonCode.MEASURED_DECODE_ERROR, damage.part))
	}

	private fun tellPieceLost(
		backend: MediaBackend,
		atSeconds: Double?,
	) {
		val place: String = atSeconds?.let { " near $it s" } ?: ""
		val message = "one piece is gone$place, playback goes on"
		tellWarning(backend, EngineNews(CoreErrorCodes.MEDIA_ABSENT, message, ReasonCode.SOURCE_MISSING))
	}

	/** What an engine got over and plays on after. */
	private class EngineNews(
		val code: String,
		val message: String,
		val reason: ReasonCode,
		val part: Part? = null,
	)

	private fun tellWarning(
		backend: MediaBackend,
		news: EngineNews,
	) {
		val kind: String = backend::class.simpleName ?: UNKNOWN_ENGINE
		val warning =
			PlayerErrorEvent(
				code = news.code,
				message = news.message,
				severity = Severity.WARNING,
				scope = ErrorScope.backend(kind),
				context = listOfNotNull("engine" to kind, news.part?.let { "part" to it.id }).toMap(),
				reason = news.reason,
			)
		ctx.emit(CoreEvents.Warning, warning)
	}

	private inline fun <reified T : Any> forward(
		backend: MediaBackend,
		event: String,
		key: EventKey<T>,
	) {
		listen(backend, event) { payload ->
			(payload as? T)?.let { ctx.emit(key, it) }
		}
	}

	private fun attachPositionUpdates(backend: MediaBackend) {
		listen(backend, CanonicalBackendEvent.TIME_UPDATE) {
			// Between an advance and the incoming item's mount this engine is
			// still holding the outgoing one. Publishing its position here
			// hands every listener the previous item's position stamped with
			// the new item's identity.
			if (!ctx.mediaIsStale() && !finishAtGap(backend)) publishPosition(backend)
		}
	}

	private fun publishPosition(backend: MediaBackend) {
		val time: Double = backend.currentTime()
		val duration: Double = backend.publicDuration()
		ctx.internalCurrentTime = time
		if (duration.isALength()) ctx.internalDuration = duration

		// A position that advances is the engine saying it is being fed, so
		// it is also the end of a stall.
		//
		// Clearing one on `canplay` alone is a rule borrowed from a media
		// element, which re-fires canplay after every stall. VlcjVideoBackend
		// announces it once per item on purpose — twice would make anything
		// counting loads count two — and libVLC re-announces `playing` only
		// on a state change, so on the desktop neither event that could clear
		// a stall ever arrives again. Measured against the real engine: a
		// stall at the first HLS rendition switch left bufferState STALLED for
		// the remaining eighty seconds of a film playing at full rate.
		if (ctx.bufferState == BufferState.STALLED) ctx.bufferState = BufferState.IDLE

		val percentage: Double = if (duration <= 0.0) 0.0 else time / duration * PERCENT

		// Only time. progress is derived from it and throttled to
		// progressIntervalMs by TimeController, the same as the reference —
		// emitting it here put a save-the-watch-position handler on the
		// engine's own tick rate, several writes a second per viewer.
		ctx.emit(CoreEvents.Time, TimeUpdate(time = time, duration = duration, percentage = percentage))
	}

	// Every subscription is remembered so detaching a backend really detaches
	// it. Swapping engines mid-session otherwise leaves the old one's listeners
	// emitting into a player that has moved on.
	public fun detach(backend: MediaBackend) {
		// Over a copy. off() is the backend's code and not ours, and an engine
		// that unregisters a sibling handler while being asked to drop one would
		// otherwise take the whole detach down with a concurrent modification.
		for ((event, handler) in handlers.toList()) backend.off(event, handler)
		handlers.clear()
		start.forgetEngine()
		stallWatch?.fed()
	}

	private fun announceStalled() {
		if (ctx.phase == PlayerPhase.PAUSED) return
		ctx.bufferState = BufferState.STALLED
		ctx.emit(CoreEvents.BackendStalled, BackendStalledPayload(ctx.backend?.currentTime() ?: 0.0))
	}

	private fun attachStallWatch(backend: MediaBackend) {
		val watch: StallWatch = stallWatch ?: return
		listen(backend, CanonicalBackendEvent.WAITING) {
			if (!finishAtGap(backend)) watch.hungry(backend)
		}
		listen(backend, CanonicalBackendEvent.STALLED) {
			watch.engineSaidStalled()
			watch.hungry(backend)
		}
		listen(backend, CanonicalBackendEvent.PLAY) { watch.resume(backend) }
		listen(backend, CanonicalBackendEvent.PAUSE) { watch.paused() }
		listOf(
			CanonicalBackendEvent.CAN_PLAY,
			CanonicalBackendEvent.PLAYING,
			CanonicalBackendEvent.ENDED,
		).forEach { event -> listen(backend, event) { watch.fed() } }
	}

	// Hungry, and why.
	//
	// The same engine event means two different things to a viewer depending on
	// when it arrives. Before the first frame the source is still loading and a
	// spinner is expected; after playback started the buffer ran dry, and that
	// is worth saying out loud rather than showing the same spinner and hoping.
	// PLAYING is set the moment play() is called, not when the first frame
	// lands, so the spinner still covers the wait after a viewer presses play.
	private fun playbackWanted(): Boolean = ctx.playState == PlayState.PLAYING && ctx.phase != PlayerPhase.PAUSED

	// Whether this source has ever said it holds enough to play. Until it has,
	// a wait IS the source loading and the spinner belongs on screen whoever
	// asked; after it has, a wait on a player nobody is running is the engine
	// topping up behind a still picture, and saying so is a lie that never
	// clears — nothing advances to take it back.
	private var announcedCanPlay: Boolean = false

	private fun attachBufferState(backend: MediaBackend) {
		// Both gated on the player actually running.
		//
		// A player sitting still is not waiting for data, it is waiting for the
		// viewer. Media3 announces WAITING for a seek it services while stopped
		// and then never reaches CAN_PLAY, because it is never going to start —
		// so the stall announced on the way in had nothing to clear it, and the
		// chrome went on saying "buffering" over a still frame for as long as
		// the viewer left it there.
		//
		// Whether playback was ASKED for, not which phase it is in: a player
		// parked at the top has never been PAUSED, so a phase test let the
		// engine's own start-up buffering through as a stall on a picture that
		// was never moving — reported from the living room as a paused player at
		// the start showing the buffering state.
		listen(backend, CanonicalBackendEvent.WAITING) { data ->
			val worthSaying: Boolean = playbackWanted() || !announcedCanPlay
			val forTheScreen: Boolean = data === ScreenChangeWait
			if (worthSaying) {
				ctx.bufferState =
					if (start.hasFirstFrame && !forTheScreen) BufferState.STALLED else BufferState.LOADING
				if (!forTheScreen) ctx.emit(CoreEvents.BackendWaiting, Unit)
			}
		}

		listen(backend, CanonicalBackendEvent.STALLED) { announceStalled() }

		// Announced, like every other handler here. Setting the field alone
		// left the clear invisible: nothing recomputes the snapshot for a value
		// nobody emits, so a player that finished buffering while paused went on
		// reporting LOADING until some unrelated event moved the state.
		// A paused player is not waiting for data, it is waiting for the viewer.
		//
		// Media3 announces WAITING for a seek it services while paused and then
		// never reaches CAN_PLAY, because it is never going to start — so the
		// stall announced on the way in had nothing to clear it, and the chrome
		// went on saying "buffering" over a still frame for as long as the
		// viewer left it there. Pausing settles it.
		listen(backend, CanonicalBackendEvent.PAUSE) {
			ctx.bufferState = BufferState.IDLE
		}

		listen(backend, CanonicalBackendEvent.CAN_PLAY) {
			announcedCanPlay = true
			ctx.loadFailureHandler = null
			ctx.bufferState = BufferState.IDLE
			// The stream is healthy, so the retries it took to get here are spent
			// budget rather than a running total. A film watched through three bad
			// patches would otherwise die at the third having survived the first
			// two, which is the failure mode that looks least like a bug.
			recovery.progressed()
			ctx.nextSource?.ready()
			// Announced, like every other handler here: nothing recomputed the
			// chrome's own feedback overlay for a bufferState flip nobody emitted,
			// so a pre-screen preview that finished loading while paused (never
			// Playing, never a Time tick) kept "Buffering" up over a ready picture.
			ctx.emit(CoreEvents.Ready, Unit)
			start.engineOpened()
		}
	}

	// The engine's stream failures, in the stream vocabulary rather than as a
	// generic error. A chrome that wants to say "the connection dropped" rather
	// than "playback failed" needs the distinction, and it is the engine that
	// knows which one happened.
	//
	// Fatal by default: an engine that reports a stream error and keeps playing
	// is reporting a recovered one, and it does not report at all when nothing
	// went wrong. Treating them as recoverable would have a chrome swallow the
	// case where playback actually stopped.
	private fun attachStreamFailures(backend: MediaBackend) {
		attachBufferState(backend)

		listen(backend, CanonicalBackendEvent.STREAM_ERROR) {
			ctx.emit(CoreEvents.StreamError, streamError(it?.toString() ?: "", true, it as? EngineFailure))
		}

		listen(backend, CanonicalBackendEvent.ERROR) { reported ->
			val decoding = (reported as? EngineFailure)?.reason == ReasonCode.MEASURED_DECODE_ERROR
			val waitingForLine = stallWatch?.waiting == true && backend.isLineAway
			if (!decoding || !waitingForLine) {
				stallWatch?.fed()
				announceFailure(backend, reported)
			}
		}
	}

	private fun finishAtGap(
		backend: MediaBackend,
		ended: Boolean = false,
	): Boolean {
		if (!recovery.tail.reached(backend, ended)) return false
		stallWatch?.fed()
		recovery.tail.finish(backend)?.let { announceUnclaimed(backend, it) }
		return true
	}

	// The engine's own failure, which was the one name in the vocabulary nothing
	// listened for.
	//
	// Nine emit sites across the three engines announced into nothing: a decode
	// that failed, a source AVFoundation refused, libVLC giving up — and the
	// HDR-unplayable refusal, which exists to stop playback and tell the viewer
	// why, and was doing neither.
	//
	// Both events, because they answer different questions. backend:error carries
	// what the engine said and which engine said it, for a support log; error is
	// the one surface a consumer subscribes to in order to know something went
	// wrong, and it should not have to enumerate every specific failure first.
	private fun announceFailure(
		backend: MediaBackend,
		reported: Any?,
	) {
		// Stepped over before another version or another item is thought of.
		if (reported is EngineFailure && recovery.skipPiece(reported)) {
			finishAtGap(backend)
			return
		}
		if (ctx.nextSource?.takeOver(reported) == true) return
		// A failure of the item next() is loading is next()'s to answer; what it
		// does not claim is announced as before.
		val isServerAnswer: Boolean = reported is EngineFailure && reported.httpStatus != 0
		if (isServerAnswer && handOver(backend, reported)) return
		announceUnclaimed(backend, reported)
	}

	private fun handOver(
		backend: MediaBackend,
		failure: EngineFailure,
	): Boolean {
		val handler = ctx.loadFailureHandler ?: return false
		val launcher = scope ?: return false
		ctx.bufferState = BufferState.IDLE
		launcher.launch { if (!handler(failure)) announceUnclaimed(backend, failure) }
		return true
	}

	private fun announceUnclaimed(
		backend: MediaBackend,
		reported: Any?,
	) {
		val engineWord: String? = reported?.toString()?.takeIf { it.isNotBlank() }

		// Only a code that is one. Media3 reports its own name for a failure and
		// the other two report nothing at all; passing either through as a code
		// would put an identifier in a dashboard that no dashboard groups.
		val named: String? = engineWord?.takeIf { ErrorCode.parseOrNull(it) != null }

		// The reference derives this from the engine's state, where an engine in
		// error is not an engine that is buffering. It is stored here, so without
		// this a spinner keeps turning on top of an item that already failed.
		ctx.bufferState = BufferState.IDLE

		// Tried before it is announced, because a failure being recovered from is
		// not a failure a viewer needs to read about. The web swallows the same
		// ones — a fragment that did not arrive is retried three times before
		// anything reaches the page — and this port announced every one of them
		// as fatal, so a phone that walked past a wall ended the film.
		val failure: EngineFailure? = reported as? EngineFailure
		if (recovery.takeOver(failure, engineWord)) return

		failure?.givenUp?.invoke()

		val kind: String = backend::class.simpleName ?: UNKNOWN_ENGINE
		ctx.emit(CoreEvents.BackendError, BackendErrorPayload(error = engineWord, kind = kind))
		val ending =
			PlayerErrorEvent(
				code = named ?: codeOfUnnamed(failure),
				message = engineWord ?: "the engine reported a failure and did not say which",
				severity = Severity.ERROR,
				scope = ErrorScope.backend(kind),
				context =
					mapOf("engine" to kind, "reported" to engineWord) +
						listOfNotNull(failure?.part?.let { "part" to it.id }) +
						failure.factsContext(),
				reason = failure?.reason,
			)
		ctx.emit(CoreEvents.Error, ending)
		ctx.failCurrent(ending)
	}

	private fun codeOfUnnamed(failure: EngineFailure?): String =
		endingFailureCode(
			failure?.reason,
			failure?.httpStatus ?: 0,
			recovery.hasPlayed,
			ctx.loadedItem?.url,
		)

	// Only when it was not already going. An engine repeats itself and a chrome
	// that redraws on every repeat flickers for nothing.
	private fun announcePlay() {
		if (ctx.playState == PlayState.PLAYING) return

		ctx.playState = PlayState.PLAYING
		ctx.emit(CoreEvents.Play, PlaySource(ActionSource.BACKEND_SETTLE))
	}

	// Only when it was going, and only when it is not just the item finishing.
	//
	// Every engine stops its clock at the end, so a pause always rides along with
	// the ending; announcing that one would have a chrome show a paused player for
	// the instant before it shows a finished one. The web player suppresses it the
	// same way, reading the element's own ended flag.
	private fun announcePause() {
		if (ctx.playState != PlayState.PLAYING) return
		if (ctx.phase == PlayerPhase.ENDED) return

		ctx.playState = PlayState.PAUSED
		ctx.emit(CoreEvents.Pause, PlaySource(ActionSource.BACKEND_SETTLE))
	}

	// The engine's own channel, spoken rather than merely declared. A consumer
	// subscribing to backend:loaded heard nothing, ever, while the registry said
	// the event existed - which reads as a working feature.
	private fun announceLoaded(backend: MediaBackend) {
		ctx.emit(
			CoreEvents.BackendLoaded,
			BackendLoadedPayload(
				url =
					ctx.queue
						.current()
						?.url
						.orEmpty(),
				kind = BACKEND_KIND,
				duration = backend.publicDuration(),
			),
		)
	}

	// Playing, and the two stops the player did not ask for.
	//
	// Audio focus going to a call, headphones coming out, a media key the engine
	// handled itself. The field was written and nothing was told, so every
	// consumer went on showing playing: the chrome's button, the notification
	// mirroring it, and the other devices on the account.
	private fun attachTransport(backend: MediaBackend) {
		listen(backend, CanonicalBackendEvent.PLAYING) {
			val isAgain: Boolean = ctx.takePlaysAgain()
			ctx.playState = PlayState.PLAYING
			ctx.bufferState = BufferState.IDLE
			if (ctx.phase == PlayerPhase.STARTING) ctx.transitionPhase(PlayerPhase.PLAYING)
			start.enginePlaying(backend)
			if (isAgain) ctx.emit(CoreEvents.Play, PlaySource(ActionSource.BACKEND_SETTLE))
			finishAtGap(backend)
		}

		// Once per item, when a frame is really drawn: a chrome taking its
		// poster down earlier swaps a still image for a black one.
		listen(backend, CanonicalBackendEvent.FIRST_FRAME_RENDERED) { start.frameRendered() }

		listen(backend, CanonicalBackendEvent.TIME_UPDATE) { start.positionChanged(backend) }

		listen(backend, CanonicalBackendEvent.PAUSE) {
			announcePause()
			start.paused()
		}

		// The other half of the same bridge, for a start the player did not ask
		// for — focus coming back, or that same media key.
		listen(backend, CanonicalBackendEvent.PLAY) { announcePlay() }
	}

	private fun listen(
		backend: MediaBackend,
		event: String,
		handler: (Any?) -> Unit,
	) {
		val active: (Any?) -> Unit = { data ->
			val stopped: Boolean = ctx.phase == PlayerPhase.STOPPED && ctx.engineItem == null
			val disposing: Boolean = ctx.phase == PlayerPhase.DISPOSING || ctx.phase == PlayerPhase.DISPOSED
			if (!stopped && !disposing) handler(data)
		}
		backend.on(event, active)
		handlers.add(event to active)
	}
}

/**
 * Whether what the engine reported is a length the player can publish.
 *
 * Infinity is what a live stream reports, and it satisfies `> 0.0` — which is
 * what the three guards here used to say. Published, it reaches a progress bar
 * as a denominator that makes every position zero, so the bar never moves; and
 * latched into the player's own duration it reaches the ending-soon window and
 * the preload trigger, which both subtract from it.
 *
 * The web writes this branch down in `duration-resolution.test.ts`, and it was
 * the one part of that module the port did not carry over.
 */
private fun Double.isALength(): Boolean = isFinite() && this > 0.0

private fun MediaBackend.publicDuration(): Double = duration().takeIf { it.isALength() } ?: 0.0

// What the web writes into these two payloads for a plain media element. The
// desktop and mobile engines are all "media" from a consumer's point of view;
// a bridge that named the engine would make the same stream read differently
// on three platforms.
private const val BACKEND_KIND = "media"
