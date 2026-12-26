// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import android.content.Context
import androidx.media3.common.ColorInfo
import androidx.media3.common.DebugViewProvider
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.VideoGraph
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.DefaultVideoFrameProcessor
import androidx.media3.effect.SingleInputVideoGraph
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit

/**
 * Keep a processed frame in the graph until the playback loop is close to
 * its PTS. Once released to a Surface, a future frame can no longer be
 * withdrawn when the clock stops. The sink still chooses its own vsync,
 * timestamp and drop action. This adds no threads, sleeps or texture copies.
 */
@androidx.annotation.OptIn(UnstableApi::class)
internal class PendingVideoOutput(
	private val wakeup: (Boolean) -> Unit,
) : VideoGraph.Factory {
	private fun sourceOn(effectThread: EffectThread) =
		SingleInputVideoGraph.Factory(
			DefaultVideoFrameProcessor.Factory
				.Builder()
				.setEnableReplayableCache(true)
				.setExecutorService(effectThread)
				.build(),
		)

	private var active: Output? = null
	val restart = FilmRestart()
	val awaitingDecision: Boolean get() = active?.queue?.awaitingDecision == true

	fun submit(ptsUs: Long) {
		active?.watch?.submit(ptsUs)
	}

	fun canStartSeek(
		positionUs: Long,
		speed: Float,
	): Boolean = active?.watch?.canStartSeek(positionUs, speed) == true

	fun waiting(
		positionUs: Long,
		playing: Boolean,
		speed: Float,
		nowMs: Long,
	): Boolean = active?.watch?.waiting(positionUs, playing, speed, nowMs) == true

	fun resetWatch() {
		restart.reset()
		active?.watch?.reset()
	}

	fun describe(): String = "${active?.watch?.describe()} sinkHasPicture=$awaitingDecision flushing=${active?.flushing}"

	fun render(
		positionUs: Long,
		playing: Boolean,
		speed: Float,
	) {
		active?.watch?.position(positionUs, playing, speed)
		active?.queue?.advance(positionUs, playing, speed)
	}

	fun nextCheckUs(
		positionUs: Long,
		speed: Float,
		normalUs: Long,
	): Long {
		val output = active ?: return normalUs
		val next = output.queue.nextCheckUs(positionUs, speed, normalUs)
		return output.watch.nextCheckUs(positionUs, speed, next)
	}

	override fun supportsMultipleInputs(): Boolean = false

	override fun create(
		context: Context,
		outputColorInfo: ColorInfo,
		debugViewProvider: DebugViewProvider,
		listener: VideoGraph.Listener,
		listenerExecutor: Executor,
		initialTimestampOffsetUs: Long,
		renderFramesAutomatically: Boolean,
	): VideoGraph {
		val output = Output(listener, wakeup)
		val effectThread = EffectThread()
		val graph =
			sourceOn(effectThread).create(
				context,
				outputColorInfo,
				debugViewProvider,
				output,
				listenerExecutor,
				initialTimestampOffsetUs,
				renderFramesAutomatically,
			)
		active = output
		return object : VideoGraph by graph {
			private fun discard(action: () -> Unit) {
				restart.reset()
				output.queue.reset()
				output.watch.reset()
				output.flushing++
				try {
					action()
				} finally {
					// Previously posted callbacks must pass straight through
					// to the wrapper while its flush barrier is still active.
					listenerExecutor.execute { output.flushing-- }
				}
			}

			override fun renderOutputFrame(renderTimeNs: Long) {
				if (!output.closed && output.flushing == 0) output.queue.requested(renderTimeNs)
				val scheduled = if (active === output) restart.consume(renderTimeNs) else renderTimeNs
				if (scheduled != renderTimeNs) output.queue.restarted(restart.pts)
				graph.renderOutputFrame(scheduled)
			}

			override fun flush() = discard { graph.flush() }

			override fun redraw() = discard { graph.redraw() }

			override fun release() {
				if (active === output) {
					restart.reset()
					active = null
				}
				output.queue.reset()
				output.closed = true
				graph.release()
				// The next user of the display surface needs this graph's GL to be gone.
				effectThread.shutdown()
				if (!effectThread.awaitTermination(RELEASE_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
					val late = VideoFrameProcessingException("the effect graph did not release in time")
					listenerExecutor.execute { output.onError(late) }
				}
			}
		}
	}

	private companion object {
		// What Media3 allows a graph that owns its thread.
		const val RELEASE_TIMEOUT_MS = 500L
	}

	private class Output(
		private val sink: VideoGraph.Listener,
		private val wakeup: (Boolean) -> Unit,
	) : VideoGraph.Listener by sink {
		var flushing = 0
		var closed = false
		val queue = OutputTimes { sink.onOutputFrameAvailableForRendering(it, false) }
		val watch = FilmOutputWatch(queue)

		override fun onOutputFrameAvailableForRendering(
			timeUs: Long,
			redrawn: Boolean,
		) {
			if (closed) return
			if (redrawn || flushing > 0) {
				sink.onOutputFrameAvailableForRendering(timeUs, redrawn)
			} else {
				val completedHold = watch.available(timeUs)
				// Always enqueue first. Media3 may have stopped its renderers
				// for this hold, so the queue's ordinary wakeup can be false.
				if (queue.offer(timeUs) || completedHold) wakeup(completedHold)
			}
		}

		override fun onOutputSizeChanged(
			width: Int,
			height: Int,
		) {
			queue.drain()
			sink.onOutputSizeChanged(width, height)
		}

		override fun onOutputFrameRateChanged(frameRate: Float) {
			queue.drain()
			sink.onOutputFrameRateChanged(frameRate)
		}
	}
}
