// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ass

import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import tv.nomercy.libass.AssInputTimes
import tv.nomercy.player.core.ports.VideoSampleTimes
import java.util.concurrent.Executor
import kotlin.concurrent.withLock

private const val ARM_DELAY_MS = 160L
private const val RETRY_DELAY_MS = 320L
private val FILM_RATE = 23.975f..23.977f

// Changes to the playback state arrive on Media3's playback thread. Work that
// reads the last completed draw takes the same lock as the GL thread.
@OptIn(UnstableApi::class)
internal class AssPreview(
	private val frames: AssVideoEffect,
	private val worker: Executor,
	private val overlay: VideoAssOverlay,
) : VideoSampleTimes {
	val inputs: AssInputTimes = AssInputTimes()

	@Volatile
	var generation: Any = Any()
		private set

	@Volatile
	var playing: Boolean = false
		private set

	@Volatile
	private var ticket: Any? = null

	@Volatile
	private var rate = -1f

	@Volatile
	private var throughUs = -1L
	private var drawnEpoch: Any? = null
	private var lastDrawUs = -1L
	private val timer by lazy { Handler(Looper.getMainLooper()) }

	override fun inputSample(timeUs: Long): Unit = inputs.offer(timeUs)

	override fun prerollFrame(
		timeUs: Long,
		rate: Float,
	) {
		inputs.offer(timeUs)
		this.rate = rate
		throughUs = timeUs
	}

	override fun resetSamples() {
		ticket = null
		generation = Any()
		inputs.reset()
		rate = -1f
		throughUs = -1L
		overlay.clearHints()
	}

	override fun playbackStarted(value: Boolean) {
		val stopped = playing && !value
		playing = value
		if (value) ticket = null
		if (stopped) stoppedOnAPicture()
	}

	private fun stoppedOnAPicture() {
		if (overlay.pace.late) frames.redraw()
		if (!overlay.allowMotionCache) return
		val epoch = generation
		val request = Any()
		ticket = request
		worker.execute {
			frames.lock.withLock {
				val sameStop = ticket === request && drawnEpoch === epoch
				if (sameStop && overlay.ownsFrames()) arm()
			}
		}
	}

	fun drawn(
		us: Long,
		epoch: Any,
		hit: Boolean,
	) {
		if (epoch !== generation) return
		val first = drawnEpoch !== epoch
		drawnEpoch = epoch
		lastDrawUs = us
		val awaited = first || us <= throughUs || ticket != null
		if (!playing && awaited) arm() else cancel()
		if (first && !hit) cacheOnWorker(us, epoch)
	}

	private fun cacheOnWorker(
		us: Long,
		epoch: Any,
	) {
		worker.execute {
			val job = frames.lock.withLock { if (generation === epoch) overlay.cachePreview(us) else null }
			job?.invoke()
		}
	}

	fun cancel() {
		ticket = null
		if (frames.pausedOverlay === this) frames.pausedOverlay = null
	}

	fun invalidated(previousOwner: Any?) {
		if (overlay.ownsFrames(previousOwner) && drawnEpoch === generation) arm()
	}

	private fun arm() {
		val pausedOnAPicture = !playing && lastDrawUs >= 0L
		if (!pausedOnAPicture || !overlay.allowMotionCache) return
		frames.pausedOverlay = this
		val request = Any()
		ticket = request
		schedule(PausedDraw(lastDrawUs, generation, request), retry = false)
	}

	private fun isCurrent(draw: PausedDraw): Boolean = !playing && generation === draw.epoch && ticket === draw.request

	// The GL draw can precede decoder input. Allow one retry for film playback
	// and invalidate both attempts on resume, release, seek or a newer draw.
	private fun schedule(
		draw: PausedDraw,
		retry: Boolean,
	) {
		timer.postDelayed({
			if (isCurrent(draw)) worker.execute { prepare(draw, retry) }
		}, if (retry) RETRY_DELAY_MS else ARM_DELAY_MS)
	}

	private fun prepare(
		draw: PausedDraw,
		retry: Boolean,
	) {
		val fps = rate
		val work = frames.lock.withLock { pausedWork(draw, fps) } ?: return
		if (!isCurrent(draw)) return
		work.encode?.invoke()
		if (!retry && fps in FILM_RATE) retryWithoutMasks(draw)
	}

	private fun pausedWork(
		draw: PausedDraw,
		fps: Float,
	): PausedWork? {
		val armed = isCurrent(draw) && frames.pausedOverlay === this && lastDrawUs == draw.us
		return if (armed) PausedWork(overlay.pausedPreview(draw.us, fps)) else null
	}

	private fun retryWithoutMasks(draw: PausedDraw) {
		frames.lock.withLock {
			val waiting = isCurrent(draw) && frames.pausedOverlay === this
			if (waiting && !overlay.hasPreparedMasks) schedule(draw, retry = true)
		}
	}

	private data class PausedDraw(
		val us: Long,
		val epoch: Any,
		val request: Any,
	)

	private data class PausedWork(
		val encode: (() -> Long?)?,
	)
}
