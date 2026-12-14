// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.music.transition

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import tv.nomercy.player.core.errors.PlayerError
import tv.nomercy.player.core.events.BeforeEvent
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.EventKey
import tv.nomercy.player.core.events.SeekPosition
import tv.nomercy.player.core.media.PlaylistItem
import tv.nomercy.player.core.player.ActionOptions
import tv.nomercy.player.core.player.RepeatState
import tv.nomercy.player.core.plugin.Plugin
import tv.nomercy.player.core.plugin.PluginManifest
import tv.nomercy.player.core.plugin.pluginEventKey
import tv.nomercy.player.music.CrossfadeOptions
import tv.nomercy.player.music.MusicEvents
import tv.nomercy.player.music.NMMusicPlayer
import kotlin.math.roundToLong

private const val MILLIS_PER_SECOND: Double = 1_000.0

/** A server-supplied file to sound between the playing item and [nextItem]. */
public data class TransitionRequest(
    /** The item that takes over after the file; may be the playing item. */
    val nextItem: PlaylistItem,
    val url: String,
    val durationMs: Long,
    /** Position in the playing item where the file starts. */
    val outgoingStopMs: Long,
    /** Position in [nextItem] where it goes on after the file. */
    val incomingResumeMs: Long,
    /** Opaque server data, kept for the app. */
    val data: Any? = null,
)

public data class TransitionOptions(
    /** Length of each switch fade in milliseconds. */
    val fadeMs: Long = 30L,
    /** How far before the stop a seek still keeps the transition. */
    val windowMs: Long = 10_000L,
    /** How often `position` fires while the file sounds. */
    val positionIntervalMs: Long = 250L,
)

public enum class TransitionCancelReason(
    public val token: String,
) {
    NOT_READY("not-ready"),
    LOAD_FAILED("load-failed"),
    SKIP("skip"),
    SEEK("seek"),
    PAUSE("pause"),
    QUEUE_CHANGED("queue-changed"),
    ITEM_CHANGED("item-changed"),
    REPEAT_ONE("repeat-one"),
    REPLACED("replaced"),
}

/** The item the listener hears while the file sounds, and its position in milliseconds. */
public data class TransitionPosition(
    val item: PlaylistItem,
    val position: Long,
)

public data class TransitionStarted(
    val duration: Long,
)

public data class TransitionEnded(
    val item: PlaylistItem,
    val position: Long,
)

/** [position] is where the file stood (0 before it sounded). */
public data class TransitionCanceled(
    val reason: TransitionCancelReason,
    val position: Long,
)

public object TransitionEvents {
    public val Started: EventKey<TransitionStarted> = pluginEventKey(TransitionPlugin.Manifest, "started")
    public val Ended: EventKey<TransitionEnded> = pluginEventKey(TransitionPlugin.Manifest, "ended")
    public val Canceled: EventKey<TransitionCanceled> = pluginEventKey(TransitionPlugin.Manifest, "canceled")
    public val Position: EventKey<TransitionPosition> = pluginEventKey(TransitionPlugin.Manifest, "position")
}

/**
 * Plays item, a transition file, then the next item from a resume position, with
 * both switches planned on the engine's audio clock. On any failure it emits
 * `canceled` and normal playback (and the normal crossfade) carries on.
 */
@Suppress("TooManyFunctions")
public open class TransitionPlugin(
    private val player: NMMusicPlayer,
    private val opts: TransitionOptions = TransitionOptions(),
) : Plugin<TransitionOptions>() {
    public companion object Manifest : PluginManifest {
        override val id: String = "transition"
        override val version: String = "1.0.0"
    }

    override val manifest: PluginManifest get() = Manifest

    override val options: TransitionOptions get() = opts

    private enum class Phase { IDLE, WAITING, FILE }

    private var phase: Phase = Phase.IDLE
    private var generation: Int = 0
    private var request: TransitionRequest? = null
    private var outgoing: PlaylistItem? = null
    private var outgoingEndMs: Double = Double.POSITIVE_INFINITY
    private var fileStartClock: Double = 0.0
    private var allowedCrossfadeId: String? = null
    private var pendingNext: Job? = null

    override fun use() {
        on(MusicEvents.BeforeCrossfade) { event ->
            if (phase != Phase.IDLE && event.data.to.id != allowedCrossfadeId) event.preventDefault()
        }
        on(CoreEvents.BeforeNext) { event -> onBeforeNext(event) }
        on(CoreEvents.BeforeSeek) { event -> onBeforeSeek(event) }
        on(CoreEvents.BeforePause) { event -> onBeforePause(event) }
        on(CoreEvents.Item) { change ->
            if (phase == Phase.WAITING && change.item?.id != outgoing?.id) cancel(TransitionCancelReason.ITEM_CHANGED)
        }
        on(CoreEvents.Queue) { onQueueChange() }
        on(CoreEvents.QueueRemove) { onQueueChange() }
        on(CoreEvents.QueueInsert) { onQueueChange() }
        on(CoreEvents.QueueMove) { onQueueChange() }
        on(CoreEvents.QueuePrepend) { onQueueChange() }
        on(CoreEvents.Repeat) { change ->
            if (phase == Phase.WAITING && change.state == RepeatState.ONE) cancel(TransitionCancelReason.REPEAT_ONE)
        }
    }

    override fun dispose() {
        if (phase != Phase.IDLE) abort()
    }

    /** Plans a transition for the playing item. A newer prepare replaces a planned one. */
    public fun prepare(request: TransitionRequest) {
        if (phase == Phase.FILE) return
        if (phase == Phase.WAITING) cancel(TransitionCancelReason.REPLACED)

        val outgoing: PlaylistItem = player.item() ?: return
        val refusal: TransitionCancelReason? =
            when {
                player.repeatState() == RepeatState.ONE -> TransitionCancelReason.REPEAT_ONE
                !nextStillFollows(request.nextItem, outgoing) -> TransitionCancelReason.QUEUE_CHANGED
                else -> null
            }
        if (refusal != null) {
            emit(TransitionEvents.Canceled, TransitionCanceled(refusal, 0L))
            return
        }

        this.request = request
        this.outgoing = outgoing
        outgoingEndMs = player
            .backend()
            ?.duration()
            ?.takeIf { it > 0.0 }
            ?.times(MILLIS_PER_SECOND)
            ?: Double.POSITIVE_INFINITY
        plan((player.backend()?.currentTime() ?: 0.0) * MILLIS_PER_SECOND)
    }

    /** While the file sounds: the item the listener hears and its position; null otherwise. */
    public fun position(): TransitionPosition? {
        val request: TransitionRequest = request?.takeIf { phase == Phase.FILE } ?: return null
        val outgoing: PlaylistItem = outgoing ?: return null

        val elapsed: Double = fileElapsedMs()
        return if (elapsed < request.durationMs / 2.0) {
            TransitionPosition(outgoing, minOf(request.outgoingStopMs + elapsed, outgoingEndMs).roundToLong())
        } else {
            TransitionPosition(request.nextItem, matchingResumeMs(request, elapsed))
        }
    }

    private fun plan(positionMs: Double) {
        val request: TransitionRequest = request ?: return
        val planned: Int = ++generation
        val clock: Double? = player.audioClock()

        if (clock == null) {
            reset()
            emit(TransitionEvents.Canceled, TransitionCanceled(TransitionCancelReason.NOT_READY, 0L))
            return
        }

        val at: Double = clock + (request.outgoingStopMs - positionMs) / MILLIS_PER_SECOND
        phase = Phase.WAITING
        fileStartClock = at

        launch {
            val failure: Throwable? =
                try {
                    player.crossfadeToSource(request.url, CrossfadeOptions(duration = fadeSeconds(), at = at))
                    null
                } catch (cause: CancellationException) {
                    throw cause
                } catch (
                    @Suppress("TooGenericExceptionCaught") cause: Throwable,
                ) {
                    cause
                }
            if (failure == null) onFileStarted(planned) else onFileFailed(planned, failure)
        }
    }

    private fun onFileStarted(planned: Int) {
        if (planned != generation) return
        val request: TransitionRequest = request ?: return

        phase = Phase.FILE
        emit(TransitionEvents.Started, TransitionStarted(request.durationMs))
        positionLoop(planned)

        val at: Double = fileStartClock + (request.durationMs - opts.fadeMs) / MILLIS_PER_SECOND
        pendingNext =
            launch {
                val ran: Boolean =
                    try {
                        crossfadeAs(request.nextItem, request.incomingResumeMs, at)
                    } catch (cause: CancellationException) {
                        throw cause
                    } catch (
                        @Suppress("TooGenericExceptionCaught", "SwallowedException") cause: Throwable,
                    ) {
                        false
                    }
                if (ran) onNextStarted(planned) else onNextFailed(planned)
            }
    }

    private fun onFileFailed(
        planned: Int,
        cause: Throwable,
    ) {
        if (planned != generation) return
        val late: Boolean = (cause as? PlayerError)?.code == NMMusicPlayer.SOURCE_LATE

        abort()
        val reason: TransitionCancelReason =
            if (late) TransitionCancelReason.NOT_READY else TransitionCancelReason.LOAD_FAILED
        emit(TransitionEvents.Canceled, TransitionCanceled(reason, 0L))
    }

    private fun onNextStarted(planned: Int) {
        if (planned != generation) return
        val request: TransitionRequest = request ?: return

        reset()
        emit(TransitionEvents.Ended, TransitionEnded(request.nextItem, request.incomingResumeMs))
    }

    private suspend fun onNextFailed(planned: Int) {
        if (planned != generation) return
        val request: TransitionRequest = request ?: return

        reset()
        emit(TransitionEvents.Canceled, TransitionCanceled(TransitionCancelReason.LOAD_FAILED, request.durationMs))
        player.item(request.nextItem.id)
        player.time(request.incomingResumeMs / MILLIS_PER_SECOND)
    }

    private fun positionLoop(planned: Int) {
        timeout(opts.positionIntervalMs) {
            val position: TransitionPosition? = position()
            if (planned == generation && position != null) {
                emit(TransitionEvents.Position, position)
                positionLoop(planned)
            }
        }
    }

    private fun onBeforeNext(event: BeforeEvent<ActionOptions>) {
        if (phase != Phase.FILE) return
        val request: TransitionRequest = request ?: return

        event.preventDefault()
        cutTo(request.nextItem, matchingResumeMs(request, fileElapsedMs()), TransitionCancelReason.SKIP)
    }

    private fun onBeforeSeek(event: BeforeEvent<SeekPosition>) {
        val targetMs: Double = event.data.time * MILLIS_PER_SECOND
        when (phase) {
            Phase.FILE -> seekDuringFile(event, targetMs)
            Phase.WAITING -> seekWhileWaiting(targetMs)
            Phase.IDLE -> Unit
        }
    }

    private fun seekDuringFile(
        event: BeforeEvent<SeekPosition>,
        targetMs: Double,
    ) {
        val heard: TransitionPosition = position() ?: return
        event.preventDefault()
        cutTo(heard.item, targetMs.roundToLong(), TransitionCancelReason.SEEK)
    }

    private fun seekWhileWaiting(targetMs: Double) {
        val stop: Long = request?.outgoingStopMs ?: return
        val outsideWindow: Boolean = targetMs >= stop || stop - targetMs > opts.windowMs
        if (outsideWindow) {
            cancel(TransitionCancelReason.SEEK)
        } else {
            player.cancelCrossfade()
            plan(targetMs)
        }
    }

    private fun onBeforePause(event: BeforeEvent<ActionOptions>) {
        if (phase == Phase.WAITING) {
            cancel(TransitionCancelReason.PAUSE)
            return
        }
        if (phase != Phase.FILE) return

        val heard: TransitionPosition = position() ?: return
        event.preventDefault()
        cutTo(heard.item, heard.position, TransitionCancelReason.PAUSE) { player.pause() }
    }

    private fun onQueueChange() {
        val request: TransitionRequest = request ?: return
        val outgoing: PlaylistItem = outgoing ?: return
        if (phase == Phase.WAITING && !nextStillFollows(request.nextItem, outgoing)) {
            cancel(TransitionCancelReason.QUEUE_CHANGED)
        }
    }

    // Drops the transition and fades to [item] at [startMs]; the file position goes in `canceled`.
    private fun cutTo(
        item: PlaylistItem,
        startMs: Long,
        reason: TransitionCancelReason,
        then: suspend () -> Unit = {},
    ) {
        val pending: Job? = pendingNext
        cancel(reason)
        launch {
            pending?.join()
            crossfadeAs(item, startMs)
            then()
        }
    }

    private fun cancel(reason: TransitionCancelReason) {
        val position: Long = if (phase == Phase.FILE) fileElapsedMs().roundToLong() else 0L
        abort()
        emit(TransitionEvents.Canceled, TransitionCanceled(reason, position))
    }

    private fun abort() {
        reset()
        player.cancelCrossfade()
    }

    private fun reset() {
        generation += 1
        phase = Phase.IDLE
    }

    private suspend fun crossfadeAs(
        item: PlaylistItem,
        startAtMs: Long,
        at: Double? = null,
    ): Boolean {
        allowedCrossfadeId = item.id
        try {
            val ran: Boolean =
                player.crossfadeTo(
                    item,
                    CrossfadeOptions(duration = fadeSeconds(), startAtMs = startAtMs, at = at),
                )
            if (ran) player.adoptCrossfaded(item)
            return ran
        } finally {
            allowedCrossfadeId = null
        }
    }

    private fun nextStillFollows(
        next: PlaylistItem,
        outgoing: PlaylistItem,
    ): Boolean = next.id == outgoing.id || player.peekNext()?.id == next.id

    // The place in nextItem matching the file position, assuming the file's tail is time-aligned with it.
    private fun matchingResumeMs(
        request: TransitionRequest,
        elapsedMs: Double,
    ): Long = maxOf(0.0, request.incomingResumeMs - (request.durationMs - elapsedMs)).roundToLong()

    private fun fileElapsedMs(): Double {
        val duration: Double = request?.durationMs?.toDouble() ?: 0.0
        val clock: Double = player.audioClock() ?: fileStartClock
        return ((clock - fileStartClock) * MILLIS_PER_SECOND).coerceIn(0.0, duration)
    }

    private fun fadeSeconds(): Double = opts.fadeMs / MILLIS_PER_SECOND
}
