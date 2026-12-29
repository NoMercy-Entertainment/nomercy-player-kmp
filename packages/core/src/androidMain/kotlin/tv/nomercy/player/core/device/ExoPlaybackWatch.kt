// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DecoderCounters
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private const val LOOK_INTERVAL_MS = 1_000L

/** Later than this, the device slept and nothing was playing. */
private const val LONGEST_GAP_MS = 3_000L

/** Above this speed frames may be dropped on purpose. */
private const val FASTEST_WATCHED_SPEED = 1.05f

private const val MILLIS_PER_SECOND = 1_000.0

private val RUNNING_STATES: Set<Int> = setOf(Player.STATE_READY, Player.STATE_BUFFERING)

/** The engine on screen, and what it does not tell by itself. */
internal interface WatchedEngine {
	val player: ExoPlayer

	/** False while a second engine prepares: it may take the decoder for a moment. */
	val isAlone: Boolean

	/** False when a frame effect draws the picture: ExoPlayer then counts no frames. */
	val countsFrames: Boolean
}

/** Looks at ExoPlayer one time per second while it plays with a picture on screen. */
@OptIn(UnstableApi::class)
internal class ExoPlaybackWatch(
	private val scope: CoroutineScope,
	private val engine: WatchedEngine,
	private val nowMs: () -> Long = SystemClock::elapsedRealtime,
	private val proven: (PlaybackProof) -> Unit = {},
	private val trouble: (PictureTrouble, atSeconds: Double) -> Unit = { _, _ -> },
	private val found: (reason: ReasonCode, atSeconds: Double) -> Unit,
) {
	private val watch = PlaybackWatch()
	private val picture = PictureCheck()
	private var looking: Job? = null
	private var lookedAtMs: Long? = null

	/** True when what [found] is telling was wrong from the first second of the source. */
	val isFromStart: Boolean get() = watch.isFromStart

	/** Called when the state of the player changed: starts looking, or stops. */
	fun follow() {
		val player: ExoPlayer = engine.player
		val isRunning: Boolean = player.playWhenReady && player.playbackState in RUNNING_STATES
		if (!isRunning) return stop()
		if (looking?.isActive == true) return
		looking =
			scope.launch {
				while (isActive) {
					delay(LOOK_INTERVAL_MS)
					look()
				}
			}
	}

	/** Another picture, place or engine: what was counted before does not hold. */
	fun restart() {
		watch.restart()
		picture.restart()
	}

	fun stop() {
		looking?.cancel()
		looking = null
		lookedAtMs = null
		restart()
	}

	private fun look() {
		val sample: PlaybackSample = sampleOf(engine.player)
		val gapMs: Long = sample.nowMs - (lookedAtMs ?: sample.nowMs)
		lookedAtMs = sample.nowMs
		if (gapMs > LONGEST_GAP_MS) restart()
		val reason: ReasonCode? = watch.take(sample)
		if (reason != null) found(reason, sample.seconds)
		val declared: Double = engine.player.videoFormat?.frameRate?.toDouble() ?: 0.0
		picture.take(sample, declared)?.let { seen -> trouble(seen, sample.seconds) }
		if (reason == null) watch.proof(sample)?.let(proven)
	}

	private fun sampleOf(player: ExoPlayer): PlaybackSample {
		// ExoPlayer holds back until enough is loaded, so data in the buffer is no proof against the decoder yet.
		val isWaitingForData: Boolean = player.playbackState == Player.STATE_BUFFERING && player.isLoading
		return PlaybackSample(
			seconds = player.currentPosition / MILLIS_PER_SECOND,
			nowMs = nowMs(),
			isWatchable = isWatchable(player),
			bufferedAheadSeconds = if (isWaitingForData) 0.0 else player.totalBufferedDuration / MILLIS_PER_SECOND,
			frames = player.videoDecoderCounters?.takeIf { engine.countsFrames }?.frameCount(),
			soundBuffers = player.audioDecoderCounters?.updated()?.renderedOutputBufferCount,
		)
	}

	private fun isWatchable(player: ExoPlayer): Boolean {
		val isHeard: Boolean = player.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE
		val isNormalSpeed: Boolean = player.playbackParameters.speed <= FASTEST_WATCHED_SPEED
		val hasView: Boolean = player.surfaceSize.width > 0
		return engine.isAlone && hasView && isHeard && isNormalSpeed
	}
}

@OptIn(UnstableApi::class)
private fun DecoderCounters.updated(): DecoderCounters = apply { ensureUpdated() }

@OptIn(UnstableApi::class)
private fun DecoderCounters.frameCount(): FrameCount =
	updated().let { counters -> FrameCount(counters.renderedOutputBufferCount, counters.droppedBufferCount) }
