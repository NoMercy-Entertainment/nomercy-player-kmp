// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import kotlinx.coroutines.CancellationException
import tv.nomercy.player.core.errors.CoreErrorCodes
import tv.nomercy.player.core.errors.ErrorScope
import tv.nomercy.player.core.errors.PlayerError
import tv.nomercy.player.core.errors.Severity
import tv.nomercy.player.core.events.ItemSkipped
import tv.nomercy.player.core.events.PlayerErrorEvent
import tv.nomercy.player.core.ports.EngineFailure
import tv.nomercy.player.core.events.BeforeDispatchResult
import tv.nomercy.player.core.events.BeforeEvent
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.EventKey
import tv.nomercy.player.core.events.PlaySource
import tv.nomercy.player.core.events.PreventedAction
import tv.nomercy.player.core.events.SeekPosition
import tv.nomercy.player.core.media.PlaylistItem
import tv.nomercy.player.core.player.ActionOptions
import tv.nomercy.player.core.player.ActionSource
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.core.player.PlayerPhase
import tv.nomercy.player.core.player.RepeatState
import tv.nomercy.player.core.ports.LoadOptions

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
    public suspend fun play(opts: ActionOptions = ActionOptions()) {
        ctx.assertReady()
        if (!allowed(CoreEvents.BeforePlay, opts, CoreEvents.PlayPrevented)) return

        val loadedToStart: Boolean = when (loadCurrentItemIfTheEngineHasNothing()) {
            LoadStart.REFUSED -> return
            LoadStart.LOADED -> true
            LoadStart.NOT_NEEDED -> false
        }

        val priorPhase: PlayerPhase = ctx.phase
        ctx.playState = PlayState.PLAYING
        ctx.transitionPhase(PlayerPhase.STARTING)
        ctx.emit(CoreEvents.Play, PlaySource(opts.source))
        try {
            ctx.backend?.play()
        }
        catch (cause: CancellationException) {
            throw cause
        }
        // The state above is optimistic: it assumes the engine accepts. When the
        // engine refuses — a browser or OS declining playback without a user
        // gesture is the usual reason — leaving PLAYING makes every UI that
        // renders from state draw a Pause button over silence, and the viewer's
        // first press pauses something that never started. The web trio fixed
        // this in 2.2.1; this is the same fix, same `backend-refused` wire
        // reason, so a listener written against either behaves the same.
        catch (@Suppress("TooGenericExceptionCaught") cause: Throwable) {
            ctx.playState = PlayState.PAUSED
            if (ctx.phase == PlayerPhase.STARTING) {
                ctx.transitionPhase(if (priorPhase == PlayerPhase.READY) PlayerPhase.READY else PlayerPhase.PAUSED)
            }
            ctx.emit(CoreEvents.PlayPrevented, PreventedAction(BACKEND_REFUSED, opts.source))
            throw cause
        }

        // After the engine is kicked, not before it. In the reference the load
        // is still settling when playback starts, so readiness is the last thing
        // a viewer's chrome hears rather than the first — and a chrome that
        // takes its poster down on this would otherwise uncover a black frame.
        if (loadedToStart) ctx.emit(CoreEvents.MediaReady, Unit)
    }

    // queue(items) then play() plays the first item. Without this the engine is
    // told to play with nothing loaded and the viewer gets silence and a running
    // clock, which is the hardest kind of bug to report.
    //
    // Answers whether it loaded, because the caller owes the readiness
    // announcement for a load it caused and must not make one for a track that
    // was already in the engine.
    private suspend fun loadCurrentItemIfTheEngineHasNothing(): LoadStart {
        if (ctx.loadedItemId != null || ctx.queue.length() == 0) return LoadStart.NOT_NEEDED
        if (ctx.queue.currentIndex() < 0) ctx.queue.setCurrent(0)
        val item: PlaylistItem = ctx.queue.current() ?: return LoadStart.NOT_NEEDED
        return if (ctx.loadQuietly(item)) LoadStart.LOADED else LoadStart.REFUSED
    }

    private enum class LoadStart { NOT_NEEDED, LOADED, REFUSED }

    public suspend fun pause(opts: ActionOptions = ActionOptions()) {
        ctx.assertReady()
        if (!allowed(CoreEvents.BeforePause, opts, CoreEvents.PausePrevented)) return

        ctx.playState = PlayState.PAUSED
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

        ctx.loadFailureHandler = null
        ctx.playState = PlayState.STOPPED
        ctx.transitionPhase(PlayerPhase.STOPPED)
        ctx.internalCurrentTime = 0.0
        ctx.backend?.stop()
        queue.queueClear()
        queue.backlogClear()
        ctx.emit(CoreEvents.Stop, PlaySource(opts.source))
    }

    public suspend fun togglePlayback(opts: ActionOptions = ActionOptions()) {
        if (ctx.playState == PlayState.PLAYING) pause(opts) else play(opts)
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
    private class Advance(val opts: ActionOptions) {
        val tried: MutableSet<String> = mutableSetOf()
        var refreshes: Int = 0
    }

    // The engine's answer to the item next() loaded. False hands the failure back
    // to be announced like any other.
    private suspend fun answer(run: Advance, failure: EngineFailure): Boolean {
        val item: PlaylistItem = ctx.queue.current() ?: return false
        // A 401 the refresh repairs is no failure; every other outcome is one.
        val retried: Boolean = failure.code == CoreErrorCodes.UNAUTHENTICATED && refreshAndRetry(run, item)
        if (!retried) reportFailed(item, failure)
        return when (failure.code) {
            CoreErrorCodes.MEDIA_ABSENT -> skip(run, item, failure.httpStatus)
            CoreErrorCodes.SERVER_ERROR -> raiseFatal(failure)
            else -> retried
        }
    }

    private fun reportFailed(item: PlaylistItem, failure: EngineFailure) {
        ctx.emitItemFailed(
            item,
            PlayerError(
                code = failure.code,
                scope = ErrorScope.core(),
                message = "The server answered ${failure.httpStatus} for the item.",
                context = mapOf("httpStatus" to failure.httpStatus, "id" to item.id),
            ),
        )
    }

    private suspend fun skip(run: Advance, item: PlaylistItem, status: Int): Boolean {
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

    private suspend fun refreshAndRetry(run: Advance, item: PlaylistItem): Boolean {
        if (run.refreshes >= (ctx.auth?.retryAfterRefresh() ?: 1)) return false

        run.refreshes += 1
        if (ctx.authRefresher?.invoke() == false) return false

        loadAndPlay(item, run.opts, LoadOptions(startFresh = true), run)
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
                context = mapOf("httpStatus" to failure.httpStatus),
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

    public suspend fun rewind(seconds: Double, opts: ActionOptions = ActionOptions()) {
        seek((ctx.internalCurrentTime - seconds).coerceAtLeast(0.0), opts)
    }

    public suspend fun forward(seconds: Double, opts: ActionOptions = ActionOptions()) {
        seek(ctx.internalCurrentTime + seconds, opts)
    }

    // Back to the start and playing again. A refused seek stops the whole
    // thing: restarting without the seek would just be play(), which is not
    // what the caller asked for.
    public suspend fun restart(opts: ActionOptions = ActionOptions()) {
        if (seek(0.0, opts)) play(opts)
    }

    public suspend fun seek(seconds: Double, opts: ActionOptions = ActionOptions()): Boolean {
        ctx.assertReady()
        val target = SeekPosition(seconds, opts.source)
        val outcome: BeforeDispatchResult<SeekPosition> = ctx.dispatchBefore(CoreEvents.BeforeSeek, target)
        if (outcome.prevented) {
            ctx.emit(CoreEvents.SeekPrevented, PreventedAction(outcome.reason, opts.source))
            return false
        }

        val resolved: Double = outcome.data.time
        seekingTransition {
            ctx.internalCurrentTime = resolved
            ctx.emit(CoreEvents.Seek, SeekPosition(resolved, opts.source))
            ctx.backend?.currentTime(resolved)
        }
        ctx.emit(CoreEvents.Seeked, SeekPosition(resolved, opts.source))
        return true
    }

    private suspend fun advanceTo(index: Int, opts: ActionOptions, run: Advance? = null) {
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
        ctx.loadFailureHandler = run?.let { { failure: EngineFailure -> answer(it, failure) } }
        if (!ctx.loadQuietly(item, load)) return
        ctx.emit(CoreEvents.MediaReady, Unit)
        play(opts)
    }

    // Only a player that was actually going anywhere passes through SEEKING.
    // Seeking a stopped player is a position change, not a state change, and
    // announcing one would make a chrome flash a spinner over a still frame.
    private inline fun seekingTransition(doSeek: () -> Unit) {
        val before: PlayerPhase = ctx.phase
        val announce: Boolean = before == PlayerPhase.PLAYING ||
            before == PlayerPhase.PAUSED ||
            before == PlayerPhase.STARTING

        if (announce) ctx.transitionPhase(PlayerPhase.SEEKING)
        doSeek()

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
        ctx.emit(prevented, PreventedAction(outcome.reason, opts.source))
        return false
    }

    private companion object {
        // The web trio's wire value, matched exactly — a listener written
        // against either trio reads the same string.
        const val BACKEND_REFUSED: String = "backend-refused"
    }
}
