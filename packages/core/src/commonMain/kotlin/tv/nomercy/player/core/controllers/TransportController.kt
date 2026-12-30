// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import tv.nomercy.player.core.errors.CoreErrorCodes
import tv.nomercy.player.core.errors.ErrorScope
import tv.nomercy.player.core.errors.PlayerError
import tv.nomercy.player.core.errors.Severity
import tv.nomercy.player.core.events.BeforeDispatchResult
import tv.nomercy.player.core.events.BeforeEvent
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.EventKey
import tv.nomercy.player.core.events.ItemSkipped
import tv.nomercy.player.core.events.PlaySource
import tv.nomercy.player.core.events.PlayerErrorEvent
import tv.nomercy.player.core.events.PreventedAction
import tv.nomercy.player.core.events.SeekPosition
import tv.nomercy.player.core.media.PlaylistItem
import tv.nomercy.player.core.player.ActionOptions
import tv.nomercy.player.core.player.ActionSource
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.core.player.PlayerPhase
import tv.nomercy.player.core.player.PreventedReason
import tv.nomercy.player.core.player.RepeatState
import tv.nomercy.player.core.ports.BackendState
import tv.nomercy.player.core.ports.EngineFailure
import tv.nomercy.player.core.ports.LiveStreamBackend
import tv.nomercy.player.core.ports.LoadOptions
import tv.nomercy.player.core.ports.TimeRange
import tv.nomercy.player.core.ports.factsContext

private const val MILLIS_PER_SECOND = 1_000.0
private const val START_GRACE_MS: Long = 5_000

// Play, pause, stop, and moving between items.
//
// Every action follows the same five steps: refuse if the player is not in a
// state where it could mean anything, ask the before-event whether it may
// happen, stop and say why if not, change the state, then tell the engine.
// Doing it in that order is what makes a plugin's veto actually prevent the
// action rather than undo it afterwards.
@Suppress("TooManyFunctions")
public class TransportController(
	private val ctx: PlayerContext,
	private val queue: QueueController,
) {
	private var endedLoad: Int? = null

	init {
		ctx.resumePlayback = { play() }
		ctx.on(CoreEvents.Phase) { change ->
			endedLoad = if (change.to == PlayerPhase.ENDED) ctx.loadsRequested else null
		}
	}

	private var confirmation: Job? = null

	public suspend fun play(opts: ActionOptions = ActionOptions()): Unit = requestPlay(opts, automatic = false)

	internal suspend fun playAutomatically(): Unit = requestPlay(ActionOptions(), automatic = true)

	private suspend fun requestPlay(
		opts: ActionOptions,
		automatic: Boolean,
	) {
		ctx.assertReady()
		ctx.reportLog.playRequested()
		val asked: Int = ctx.halts
		ctx.pendingPlay = asked
		try {
			playWhenReady(opts, asked, automatic)
		} finally {
			if (ctx.pendingPlay == asked) ctx.pendingPlay = null
		}
	}

	private suspend fun playWhenReady(
		opts: ActionOptions,
		asked: Int,
		automatic: Boolean,
	) {
		if (!allowed(CoreEvents.BeforePlay, opts, CoreEvents.PlayPrevented)) return
		if (asked != ctx.halts || !waitForOpenLoad(opts)) return

		if (!loadCurrentItemIfTheEngineHasNothing() || asked != ctx.halts) return
		if (hasPlaceToStart(opts) && asked == ctx.halts) startPlayback(opts, automatic)
	}

	// A position that left the live window moves back into it, and an ended item starts over.
	private suspend fun hasPlaceToStart(opts: ActionOptions): Boolean {
		ctx.expiredPosition()?.let { seek(it, opts) }
		return endedLoad != ctx.loadsRequested || seek(0.0, opts)
	}

	private suspend fun startPlayback(
		opts: ActionOptions,
		automatic: Boolean,
	) {
		confirmation?.cancel()
		val priorPhase: PlayerPhase = ctx.phase
		val load = ctx.loadsRequested
		ctx.playPending = false
		ctx.playState = PlayState.PLAYING
		ctx.transitionPhase(PlayerPhase.STARTING)
		if (!opts.silent) ctx.emit(CoreEvents.Play, PlaySource(opts.source))
		try {
			val refusal = startRefusal(automatic)
			if (refusal != null) {
				refuseStart(load, priorPhase, opts, refusal)
			} else if (automatic && ctx.phase == PlayerPhase.STARTING) {
				watchStart(load, opts)
			}
		} catch (cause: CancellationException) {
			throw cause
		} catch (
			@Suppress("TooGenericExceptionCaught") cause: Throwable,
		) {
			refuseStart(load, priorPhase, opts, cause)
			throw cause
		}
	}

	private suspend fun startRefusal(automatic: Boolean): IllegalStateException? =
		try {
			ctx.backend?.play()
			null
		} catch (canceled: CancellationException) {
			throw canceled
		} catch (refusal: IllegalStateException) {
			if (!automatic) throw refusal
			refusal
		}

	private fun watchStart(
		load: Int,
		opts: ActionOptions,
	) {
		val asked = ctx.halts
		confirmation =
			(queue.scope ?: ctx.ownedScope.value).launch {
				delay(START_GRACE_MS)
				val pending = ctx.loadsRequested == load && asked == ctx.halts
				val paused = ctx.phase == PlayerPhase.STARTING && ctx.backend?.state() == BackendState.PAUSED
				if (pending && paused) refuseStart(load, PlayerPhase.PAUSED, opts)
			}
	}

	private fun refuseStart(
		load: Int,
		priorPhase: PlayerPhase,
		opts: ActionOptions,
		cause: Throwable? = null,
	) {
		if (ctx.loadsRequested == load) undoPlay(priorPhase, opts)
		val reason = PreventedReason.BACKEND_REFUSED.id
		val refused = cause?.let { PreventedAction(reason, opts.source, it) } ?: PreventedAction(reason, opts.source)
		ctx.emit(CoreEvents.PlayPrevented, refused)
	}

	private fun undoPlay(
		priorPhase: PlayerPhase,
		opts: ActionOptions,
	) {
		val wasPlaying = ctx.playState == PlayState.PLAYING
		ctx.playState = PlayState.PAUSED
		if (ctx.phase == PlayerPhase.STARTING) {
			ctx.transitionPhase(if (priorPhase == PlayerPhase.READY) PlayerPhase.READY else PlayerPhase.PAUSED)
		}
		if (wasPlaying && !opts.silent) ctx.emit(CoreEvents.Pause, PlaySource(opts.source))
	}

	/** False: the load left nothing to play, or a pause or stop came while waiting for it. */
	private suspend fun waitForOpenLoad(opts: ActionOptions): Boolean {
		if (!ctx.loadTurn.isLocked) return true
		val asked: Int = ctx.halts
		val load = ctx.loadsRequested
		ctx.playPending = true
		ctx.awaitOpenLoad()
		val isWanted: Boolean = asked == ctx.halts && load == ctx.loadsRequested
		if (isWanted && ctx.isLoadRefused) {
			ctx.emit(CoreEvents.PlayPrevented, PreventedAction(PreventedReason.NOTHING_LOADED.id, opts.source))
		}
		return isWanted && ctx.loadedItemId != null
	}

	private suspend fun loadCurrentItemIfTheEngineHasNothing(): Boolean {
		if (ctx.loadedItemId != null) return true
		if (ctx.queue.length() > 0 && ctx.queue.currentIndex() < 0) ctx.queue.setCurrent(0)
		val item: PlaylistItem? = ctx.playbackItem
		if (item == null) return ctx.phase != PlayerPhase.STOPPED
		// A title that failed halfway goes on where it stopped.
		val seconds = if (item.id == ctx.playedItemId) ctx.internalCurrentTime else 0.0
		val place = LoadOptions(startPositionMs = (seconds * MILLIS_PER_SECOND).toLong())
		return ctx.loadSource(item, place, playWhenReady = true)
	}

	public suspend fun pause(opts: ActionOptions = ActionOptions()) {
		ctx.assertReady()
		if (!allowed(CoreEvents.BeforePause, opts, CoreEvents.PausePrevented)) return

		ctx.halts++
		ctx.canResume = false
		ctx.playState = PlayState.PAUSED
		ctx.playPending = false
		ctx.transitionPhase(PlayerPhase.PAUSED)
		ctx.emit(CoreEvents.Pause, PlaySource(opts.source))
		ctx.backend?.pause()
	}

	// A viewer ending the session, not the item merely finishing (that is
	// Ended, which advances to the next queued item rather than tearing
	// anything down — see MediaSessionPlugin's own comment on the two).
	// Empties the queue and zeroes the clock the same way the reference's
	// own stop() always did: a stop that leaves the queue loaded and the
	// scrubber sitting at the last position it played is a pause wearing a
	// stop's name, confirmed live, real device, 2026-08-12 (the transport,
	// the notification and the play/pause icon all correctly recognised
	// STOPPED — only the queue and the elapsed time were left behind).
	public suspend fun stop(opts: ActionOptions = ActionOptions()) {
		ctx.assertReady()
		if (!allowed(CoreEvents.BeforeStop, opts, CoreEvents.StopPrevented)) return

		ctx.endPlayback()
		ctx.transitionPhase(PlayerPhase.STOPPED)
		ctx.internalCurrentTime = 0.0
		ctx.backend?.stop()
		ctx.offers?.leaveItem()
		queue.queueClear()
		queue.backlogClear()
		ctx.emit(CoreEvents.Stop, PlaySource(opts.source))
	}

	public suspend fun togglePlayback(opts: ActionOptions = ActionOptions()) {
		if (ctx.wantsPlayback) pause(opts) else play(opts)
	}

	// Where the repeat modes live. ONE reloads the same item without moving the
	// cursor, but only when the track ended on its own; ALL wraps to the top; OFF says the queue is done rather than
	// silently doing nothing, so a chrome can show it.
	public suspend fun next(opts: ActionOptions = ActionOptions()) {
		ctx.assertReady()
		if (!allowed(CoreEvents.BeforeNext, opts, CoreEvents.NextPrevented)) return

		ctx.emit(CoreEvents.Next, PlaySource(opts.source))
		val run = Advance(opts)
		when {
			ctx.repeatState == RepeatState.ONE && opts.source == ActionSource.AUTO_ADVANCE ->
				ctx.queue.current()?.let { loadAndPlay(it, opts, run = run) }
			ctx.queue.peekNext() != null -> advanceTo(ctx.queue.currentIndex() + 1, opts, run)
			ctx.repeatState == RepeatState.ALL -> advanceTo(0, opts, run)
			else -> ctx.emit(CoreEvents.QueueExhausted, Unit)
		}
	}

	// One next() call: the ids it tried bound any run of missing items, and the
	// refresh count bounds the 401 retries.
	private class Advance(
		val opts: ActionOptions,
	) {
		val tried: MutableSet<String> = mutableSetOf()
		var refreshes: Int = 0
	}

	// The engine's answer to the item next() loaded. False hands the failure back
	// to be announced like any other.
	private suspend fun answer(
		run: Advance,
		failure: EngineFailure,
	): Boolean {
		val item: PlaylistItem = ctx.playbackItem ?: return false
		// A 401 the refresh repairs is no failure; every other outcome is one.
		val retried: Boolean = failure.code == CoreErrorCodes.UNAUTHENTICATED && refreshAndRetry(run, item)
		if (!retried) reportFailed(item, failure)
		return when (failure.code) {
			CoreErrorCodes.MEDIA_ABSENT -> skip(run, item, failure.httpStatus)
			CoreErrorCodes.SERVER_ERROR, CoreErrorCodes.STREAM_SERVER_ERROR -> raiseFatal(failure)
			else -> retried
		}
	}

	private fun reportFailed(
		item: PlaylistItem,
		failure: EngineFailure,
	) {
		ctx.emitItemFailed(
			item,
			PlayerError(
				code = failure.code,
				scope = ErrorScope.core(),
				message = "The server answered ${failure.httpStatus} for the item.",
				context =
					mapOf("httpStatus" to failure.httpStatus, "id" to item.id, "reason" to failure.reason?.id) +
						failure.factsContext(),
			),
			mayResume = failure.mayResume,
		)
	}

	private suspend fun skip(
		run: Advance,
		item: PlaylistItem,
		status: Int,
	): Boolean {
		ctx.emit(CoreEvents.ItemSkipped, ItemSkipped(item, status))

		val following: PlaylistItem? = ctx.queue.peekNext()
		if (following == null || following.id in run.tried) {
			ctx.loadFailureHandler = null
			ctx.emit(CoreEvents.QueueExhausted, Unit)
			return true
		}

		ctx.queue.setCurrent(ctx.queue.currentIndex() + 1)
		loadAndPlay(following, run.opts, LoadOptions(startFresh = true), run)
		return true
	}

	private suspend fun refreshAndRetry(
		run: Advance,
		item: PlaylistItem,
	): Boolean {
		if (run.refreshes >= (ctx.auth?.retryAfterRefresh() ?: 1)) return false

		run.refreshes += 1
		val load = ctx.loadsRequested
		val renewed = ctx.authRefresher?.invoke()
		if (load == ctx.loadsRequested) {
			if (renewed == false) return false
			loadAndPlay(item, run.opts, LoadOptions(startFresh = true), run)
		}
		return true
	}

	// The server is up and failing, so the items after this one will fail too.
	private fun raiseFatal(failure: EngineFailure): Boolean {
		ctx.loadFailureHandler = null
		ctx.playState = PlayState.ERROR
		ctx.emit(
			CoreEvents.Fatal,
			PlayerErrorEvent(
				code = failure.code,
				message = "The server answered ${failure.httpStatus} for the item.",
				severity = Severity.FATAL,
				scope = ErrorScope.core(),
				context = mapOf("httpStatus" to failure.httpStatus) + failure.factsContext(),
				reason = failure.reason,
			),
		)
		return true
	}

	// No exhausted event at the start of the queue: reaching the beginning is
	// not the same event as running out, and a chrome that showed "queue
	// finished" for pressing back on track one would be wrong.
	public suspend fun previous(opts: ActionOptions = ActionOptions()) {
		ctx.assertReady()
		if (!allowed(CoreEvents.BeforePrevious, opts, CoreEvents.PreviousPrevented)) return

		ctx.emit(CoreEvents.Previous, PlaySource(opts.source))
		if (ctx.queue.peekPrevious() != null) advanceTo(ctx.queue.currentIndex() - 1, opts)
	}

	public suspend fun rewind(
		seconds: Double,
		opts: ActionOptions = ActionOptions(),
	) {
		if (seconds.isSafeSeek()) seek(ctx.internalCurrentTime - seconds, opts)
	}

	public suspend fun forward(
		seconds: Double,
		opts: ActionOptions = ActionOptions(),
	) {
		if (seconds.isSafeSeek()) seek(ctx.internalCurrentTime + seconds, opts)
	}

	// Back to the start and playing again. A refused seek stops the whole
	// thing: restarting without the seek would just be play(), which is not
	// what the caller asked for.
	public suspend fun restart(opts: ActionOptions = ActionOptions()) {
		if (seek(0.0, opts)) play(opts)
	}

	public suspend fun seek(
		seconds: Double,
		opts: ActionOptions = ActionOptions(),
	): Boolean {
		ctx.assertReady()
		if (!seconds.isSafeSeek()) return false
		val target = SeekPosition(ctx.seekTarget(seconds), opts.source)
		val outcome: BeforeDispatchResult<SeekPosition> = ctx.dispatchBefore(CoreEvents.BeforeSeek, target)
		return finishSeek(outcome, opts)
	}

	private suspend fun finishSeek(
		outcome: BeforeDispatchResult<SeekPosition>,
		opts: ActionOptions,
	): Boolean {
		if (closing) return false
		if (outcome.prevented) {
			ctx.emit(CoreEvents.SeekPrevented, PreventedAction(outcome, opts.source))
		}

		if (outcome.prevented || !outcome.data.time.isSafeSeek()) return false
		return moveUnlessClosing(SeekPosition(ctx.seekTarget(outcome.data.time), opts.source))
	}

	private suspend fun moveUnlessClosing(position: SeekPosition): Boolean {
		seekingTransition {
			ctx.internalCurrentTime = position.time
			ctx.emit(CoreEvents.Seek, position)
			ctx.offers?.seek(position.time)
		}
		if (!closing) ctx.moveTo(position)
		return !closing
	}

	private val closing: Boolean
		get() = ctx.phase == PlayerPhase.DISPOSING || ctx.phase == PlayerPhase.DISPOSED

	private suspend fun advanceTo(
		index: Int,
		opts: ActionOptions,
		run: Advance? = null,
	) {
		// The cursor moves before the media does, so the item event a chrome
		// renders arrives before the buffering it is about to show.
		ctx.queue.setCurrent(index)
		ctx.queue.current()?.let { loadAndPlay(it, opts, LoadOptions(startFresh = true), run) }
	}

	private suspend fun loadAndPlay(
		item: PlaylistItem,
		opts: ActionOptions,
		load: LoadOptions = LoadOptions(),
		run: Advance? = null,
	) {
		run?.tried?.add(item.id)
		val handler: (suspend (EngineFailure) -> Boolean)? = run?.let { { failure -> answer(it, failure) } }
		val asked: Int = ctx.halts
		if (!ctx.loadSource(item, load, playWhenReady = true, onFailure = handler)) return
		if (asked == ctx.halts) play(opts)
	}

	// Only a player that was actually going anywhere passes through SEEKING.
	// Seeking a stopped player is a position change, not a state change, and
	// announcing one would make a chrome flash a spinner over a still frame.
	private inline fun seekingTransition(doSeek: () -> Unit) {
		val before: PlayerPhase = ctx.phase
		val announce: Boolean =
			before == PlayerPhase.PLAYING ||
				before == PlayerPhase.PAUSED ||
				before == PlayerPhase.STARTING

		if (announce) ctx.transitionPhase(PlayerPhase.SEEKING)
		doSeek()
		if (closing) return

		// Seeking off the end LEAVES the end, and nothing here did that.
		//
		// The phase stayed ENDED through the seek and after it, so an episode
		// scrubbed back to zero sat at its own end: the chrome kept the replay
		// state, the transport had nothing to resume, and a play() found a
		// player that believed it was finished. Filed three times as "restart
		// episode does not actually start the episode after seeking back to 0".
		//
		// Paused rather than playing, because a seek is a position change and
		// not a decision to start. The restart the app performs is a seek and
		// then a play, and the play now lands somewhere it can work.
		if (before == PlayerPhase.ENDED) {
			ctx.transitionPhase(PlayerPhase.PAUSED)
		} else if (announce) {
			ctx.transitionPhase(before)
		}
	}

	// The before/prevented pair, written once. Returning false means the
	// caller stops; the reason has already been announced.
	private suspend fun allowed(
		before: EventKey<BeforeEvent<ActionOptions>>,
		opts: ActionOptions,
		prevented: EventKey<PreventedAction>,
	): Boolean {
		val outcome: BeforeDispatchResult<ActionOptions> = ctx.dispatchBefore(before, opts)
		if (!outcome.prevented) return true
		ctx.emit(prevented, PreventedAction(outcome, opts.source))
		return false
	}
}

private fun PlayerContext.expiredPosition(): Double? {
	if (phase != PlayerPhase.PAUSED) return null
	val window = liveWindow() ?: return null
	return backend?.currentTime()?.takeUnless { it in window }
}

internal fun PlayerContext.liveWindow(): TimeRange? {
	if ((backend as? LiveStreamBackend)?.isLive() != true) return null
	val ranges = backend?.seekableRanges().orEmpty()
	val range =
		if (ranges.isEmpty()) {
			TimeRange(0.0, backend?.duration() ?: 0.0)
		} else {
			TimeRange(ranges.first().start, ranges.last().end)
		}
	return range.takeIf { it.duration > 0 && it.end.isFinite() }
}

private fun PlayerContext.moveTo(position: SeekPosition) {
	val engine = backend ?: return emit(CoreEvents.Seeked, position)
	val previous = engine.currentTime()
	val settled = seekPosition.current == null && previous == position.time
	if (isOpening) {
		seekPosition.begin(position.time).whenReady = {
			seekPosition.clear()
			internalCurrentTime = seekTarget(position.time)
			moveTo(position.copy(time = internalCurrentTime))
		}
		return
	}
	val request = seekPosition.begin(position.time, from = previous)
	request.onSettled = { emit(CoreEvents.Seeked, position.copy(time = it)) }
	engine.currentTime(position.time)
	val now = engine.currentTime()
	if (now != previous || settled) seekPosition.finish(request, now)
}

private fun PlayerContext.seekTarget(seconds: Double): Double {
	liveWindow()?.let { return seconds.coerceIn(it.start, it.end) }
	val length: Double = internalDuration
	val isLive: Boolean = (backend as? LiveStreamBackend)?.isLive() == true
	val ends: Boolean = !isOpening && !isLive && length.isFinite() && length > 0.0
	return if (ends) seconds.coerceIn(0.0, length) else seconds.coerceAtLeast(0.0)
}
