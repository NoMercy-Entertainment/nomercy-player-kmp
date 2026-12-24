// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.subtitles

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay

private const val QUEUE_DEPTH = 32

// Coalesce missed deadlines while retaining the first frame still in the future.
internal class DecoderFrames(
	private val leadNs: Long = DISPLAY_LEAD_NS,
	private val nowNs: () -> Long = System::nanoTime,
) : AssFrameCatchUp {
	private val ticks = Channel<AssFrameTick>(QUEUE_DEPTH, BufferOverflow.DROP_OLDEST)

	private var pending: AssFrameTick? = null
	private var selectedNs = 0L
	private var workNs = 0L

	private val gate = ReleaseGate(nowNs, { delay(it) }, leadNs)

	@Volatile
	private var retired = false

	fun retire() {
		retired = true
		ticks.cancel()
	}

	fun announce(
		ptsSeconds: Double,
		releaseNs: Long,
	) {
		ticks.trySend(AssFrameTick(subtitleTimeMillis(ptsSeconds), releaseNs))
	}

	private fun checkActive() {
		if (retired) throw CancellationException("Video timeline changed")
	}

	override suspend fun next(): AssFrameTick {
		checkActive()
		val first = pending ?: ticks.receive()
		pending = null
		workNs = 0L
		selectedNs = nowNs()
		return newestDue(selectedNs) ?: first
	}

	override fun pollDue(): AssFrameTick? {
		checkActive()
		// A slow sign already spent the time reserved for a display handoff. Publish it now, and
		// leave the queue intact so next() jumps to the newest due frame, even across a scene cut.
		if (workNs >= leadNs) return null
		val now = nowNs()
		return newestDue(now)?.also { selectedNs = now }
	}

	private fun newestDue(now: Long): AssFrameTick? {
		// The deadline is the same one awaitRelease uses. Taking a later frame
		// before that point would move a sign early, especially during a pause.
		val deadline = now + leadNs
		var latest: AssFrameTick? = null
		while (true) {
			val next = pending ?: ticks.tryReceive().getOrNull() ?: return latest
			if (next.releaseNs > deadline) {
				pending = next
				return latest
			}
			pending = null
			latest = next
		}
	}

	override suspend fun awaitRelease(tick: AssFrameTick) {
		checkActive()
		// Count render work across replacements of this picture. The gate's
		// intentional sleep and the time waiting for the decoder do not count.
		workNs += (nowNs() - selectedNs).coerceAtLeast(0L)
		gate.await(tick.releaseNs)
		checkActive()
	}
}
