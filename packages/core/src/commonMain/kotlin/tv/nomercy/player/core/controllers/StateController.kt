// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.PreventedAction
import tv.nomercy.player.core.events.RepeatChange
import tv.nomercy.player.core.events.ShuffleChange
import tv.nomercy.player.core.player.ActionOptions
import tv.nomercy.player.core.player.BufferState
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.core.player.PlayerPhase
import tv.nomercy.player.core.player.PlayerState
import tv.nomercy.player.core.player.RepeatState
import tv.nomercy.player.core.player.ShuffleState
import tv.nomercy.player.core.player.VolumeState

private const val MUTED_LEVEL = 0
private const val BUFFER_SAMPLE_MS = 500L

// Repeat and shuffle, and the one place the whole player's state is readable at
// once.
//
// The snapshot is derived, never stored. The context is the single source of
// truth and this recomputes from it whenever anything moves, so a snapshot
// cannot disagree with the player it came from — the failure you get from
// keeping a parallel copy and updating it in nineteen places.
@Suppress("TooManyFunctions")
public class StateController(
	private val ctx: PlayerContext,
	private val queue: QueueController,
	private val time: TimeController,
) {
	private val mutable: MutableStateFlow<PlayerState> = MutableStateFlow(PlayerState())

	// Collected by a chrome. StateFlow conflates equal values, so a recompute
	// that changes nothing costs no recomposition.
	public val stateFlow: StateFlow<PlayerState> = mutable.asStateFlow()

	init {
		// Every event that can move the snapshot, subscribed once. Adding a
		// state field without adding its event here is the way this goes wrong;
		// the flow simply stops updating for that field.
		ctx.on(CoreEvents.PlayPending) { recompute() }
		ctx.on(CoreEvents.Play) { recompute() }
		ctx.on(CoreEvents.Pause) { recompute() }
		ctx.on(CoreEvents.Stop) { recompute() }
		ctx.on(CoreEvents.ItemFailed) { recompute() }
		ctx.on(CoreEvents.Fatal) { recompute() }
		ctx.on(CoreEvents.Phase) { recompute() }
		ctx.on(CoreEvents.Volume) { recompute() }
		ctx.on(CoreEvents.Mute) { recompute() }
		ctx.on(CoreEvents.Seek) { recompute() }
		ctx.on(CoreEvents.Seeked) { recompute() }
		ctx.on(CoreEvents.Time) { recompute() }
		// The length of the item, which was the field this list forgot — exactly
		// the failure the note above describes. BackendBridge learns it from
		// `loadedmetadata` and announces it, and nothing recomputed, so the flow
		// reported a duration of zero for an item that was loaded and not yet
		// playing. A chrome projecting from the flow then had no length to divide
		// by: the bar drew no progress, chapter markers computed against zero and
		// came out empty, and a scrubber mapped every position on the strip to the
		// start of the film. It corrected itself on the first play or time tick,
		// which is why it survived — the broken window is the one before a viewer
		// has pressed anything, and scrubbing before playing is a thing people do.
		ctx.on(CoreEvents.Duration) { recompute() }
		ctx.on(CoreEvents.Item) { recompute() }
		ctx.on(CoreEvents.QueueMutated) { recompute() }
		ctx.on(CoreEvents.Repeat) { recompute() }
		ctx.on(CoreEvents.Shuffle) { recompute() }
		ctx.on(CoreEvents.PlaybackRate) { recompute() }
		ctx.on(CoreEvents.SeekStep) { recompute() }
		// The buffer, which was the SECOND field this list forgot, in exactly
		// the way the note above describes. bufferState is in the snapshot and
		// no buffer event was subscribed, so the flow reported whatever the
		// buffer was doing at the last unrelated recompute.
		//
		// Both directions matter and the clearing one is what a viewer sees: a
		// player paused before its first frame gets no play, no time and no
		// duration afterwards, so nothing recomputed and the spinner stayed on
		// screen over a stream that was ready to go.
		ctx.on(CoreEvents.BackendWaiting) { recompute() }
		ctx.on(CoreEvents.BackendStalled) { recompute() }
		// And the clear, which no event carries.
		//
		// Adding one was the obvious move and it is wrong: the conformance gate
		// rejected `backend:canplay` because the web contract has no such event,
		// and inventing API to publish a field is how two ecosystems drift. The
		// field announces itself instead, so a value and its publication cannot
		// come apart again.
		ctx.onBufferStateChange = { recompute() }
		recompute()
	}

	public fun state(): PlayerState = snapshot()

	public fun playState(): PlayState =
		when {
			ctx.playPending -> PlayState.LOADING
			ctx.playState != PlayState.IDLE -> ctx.playState
			ctx.loadFailed -> PlayState.ERROR
			ctx.bufferState == BufferState.LOADING -> PlayState.LOADING
			else -> PlayState.IDLE
		}

	public fun volumeState(): VolumeState = ctx.volumeState

	public fun repeatState(): RepeatState = ctx.repeatState

	public suspend fun repeatState(
		state: RepeatState,
		opts: ActionOptions = ActionOptions(),
	) {
		if (ctx.repeatState == state) return

		val outcome = ctx.dispatchBefore(CoreEvents.BeforeRepeat, RepeatChange(state))
		if (outcome.prevented) {
			ctx.emit(CoreEvents.RepeatPrevented, PreventedAction(outcome, opts.source))
			return
		}

		ctx.repeatState = outcome.data.state
		ctx.emit(CoreEvents.Repeat, RepeatChange(ctx.repeatState))
	}

	public fun shuffleState(): ShuffleState = ctx.shuffleState

	// The boolean form exists because a toggle switch has a boolean, and making
	// every caller map true to an enum constant is friction with no payoff.
	public suspend fun shuffleState(
		enabled: Boolean,
		opts: ActionOptions = ActionOptions(),
	) {
		shuffleState(if (enabled) ShuffleState.ON else ShuffleState.OFF, opts)
	}

	public suspend fun shuffleState(
		state: ShuffleState,
		opts: ActionOptions = ActionOptions(),
	) {
		if (ctx.shuffleState == state) return

		val outcome = ctx.dispatchBefore(CoreEvents.BeforeShuffle, ShuffleChange(state))
		if (outcome.prevented) {
			ctx.emit(CoreEvents.ShufflePrevented, PreventedAction(outcome, opts.source))
			return
		}

		ctx.shuffleState = outcome.data.state
		// Turning it on reorders what is left; turning it off leaves the order
		// alone, because unshuffling into the original order would move the
		// item the viewer is on.
		if (ctx.shuffleState == ShuffleState.ON) queue.queueShuffle()
		ctx.emit(CoreEvents.Shuffle, ShuffleChange(ctx.shuffleState))
	}

	internal fun followPausedBuffer(scope: CoroutineScope) {
		var sampling: Job? = null
		ctx.on(CoreEvents.Phase) {
			sampling?.cancel()
			if (ctx.phase == PlayerPhase.PAUSED) {
				sampling = scope.launch { sampleBuffer() }
			}
		}
	}

	private suspend fun sampleBuffer() {
		while (ctx.phase == PlayerPhase.PAUSED && !ctx.loadFailed) {
			delay(BUFFER_SAMPLE_MS)
			val buffered = time.buffered()
			if (buffered != mutable.value.buffered) recompute()
		}
	}

	private fun recompute() {
		mutable.value = snapshot()
	}

	private fun snapshot(): PlayerState {
		val muted: Boolean = ctx.volumeState == VolumeState.MUTED
		return PlayerState(
			phase = ctx.phase,
			playState = playState(),
			playPending = ctx.playPending,
			time = ctx.internalCurrentTime,
			duration = ctx.internalDuration,
			buffered = time.buffered(),
			// Why the picture is not moving, which is a different question from
			// how much of it has arrived — and the second field this snapshot
			// declared and never filled in. PlayerState carried the default for
			// every player that has ever run, so ChromeStateAdapter's `buffering`
			// flag was false through every stall there has been: the spinner it
			// drives could not appear, whatever the connection did.
			bufferState = ctx.bufferState,
			volume = if (muted) MUTED_LEVEL else ctx.internalVolume,
			muted = muted,
			volumeState = ctx.volumeState,
			playbackRate = ctx.playbackRate,
			seekStep = ctx.seekStep,
			item = queue.item(),
			index = queue.index(),
			queueLength = queue.queueLength(),
			repeatState = ctx.repeatState,
			shuffleState = ctx.shuffleState,
		)
	}
}
