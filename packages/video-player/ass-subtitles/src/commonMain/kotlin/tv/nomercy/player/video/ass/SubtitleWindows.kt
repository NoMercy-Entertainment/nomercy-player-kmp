// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ass

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import tv.nomercy.libass.TrackEvent
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

private const val LEAD_MS = 15_000L
private const val RETRY_AFTER_MS = 10_000L

/** Where the lines come from and where they go. */
internal interface WindowPorts {
	/** The header part without [fromMs], else the window at that time. */
	suspend fun read(fromMs: Long?): String

	suspend fun open(header: String)

	suspend fun add(events: List<TrackEvent>)

	suspend fun dropBefore(positionMs: Long)

	suspend fun clear()

	fun shown()

	fun failed(error: Exception)
}

private class WindowRequest(
	val fromMs: Long,
	val positionMs: Long,
	val jump: Boolean,
)

/**
 * A subtitle read in time windows, the web plugin's `SubtitleWindows`.
 * Every call comes from one thread; [close] may come from any.
 */
internal class SubtitleWindows(
	private val scope: CoroutineScope,
	private val ports: WindowPorts,
) {
	var fileBytes: Long? = null
		private set

	private var version = ""

	// The held lines are complete in [from, until).
	private var from = 0L
	private var until = 0L
	private var lead = 0L
	private var generation = 0
	private var asking = false
	private var failedAt: Long? = null

	// Until the first window is in, [start] owns the reading.
	private var started = false

	@kotlin.concurrent.Volatile
	private var closed = false

	/** Opens the header and the window at [positionMs]. Throws when either cannot be read. */
	suspend fun start(positionMs: Long) {
		open()
		load(jumpTo(positionMs), generation)
		started = true
	}

	fun time(positionMs: Long) {
		val busy = asking || justFailed(positionMs)
		if (!running() || busy) return
		if (positionMs !in from..<until) {
			ask(jumpTo(positionMs))
		} else if (positionMs >= until - lead) {
			ask(WindowRequest(until, positionMs, jump = false))
		}
	}

	fun seek(positionMs: Long) {
		if (!running()) return
		failedAt = null
		generation++
		asking = false
		time(positionMs)
	}

	fun close() {
		closed = true
	}

	private fun running(): Boolean = started && !closed

	private fun justFailed(positionMs: Long): Boolean {
		val failed = failedAt ?: return false
		return abs(positionMs - failed) < RETRY_AFTER_MS
	}

	private fun ask(request: WindowRequest) {
		val current = ++generation
		asking = true
		failedAt = null
		scope.launch {
			try {
				load(request, current)
			} catch (error: CancellationException) {
				throw error
			} catch (
				@Suppress("TooGenericExceptionCaught") error: Exception,
			) {
				if (!stale(current)) {
					failedAt = request.positionMs
					ports.failed(error)
				}
			} finally {
				if (current == generation) asking = false
			}
		}
	}

	private fun stale(current: Int): Boolean = closed || current != generation

	private suspend fun open() {
		val part = headerPart(ports.read(null))
		if (closed) return
		version = part.version
		fileBytes = part.fileBytes
		ports.open(part.header)
	}

	private suspend fun load(
		request: WindowRequest,
		current: Int,
	) {
		var window = timeWindow(ports.read(request.fromMs))
		if (stale(current)) return
		if (window.version == version) {
			feed(window, request.positionMs, request.jump)
			return
		}
		// The file changed: everything held belongs to the old one.
		open()
		window = timeWindow(ports.read(request.fromMs))
		if (stale(current)) return
		check(window.version == version) { "subtitle file keeps changing while it is read" }
		feed(window, request.positionMs, jump = true)
	}

	private suspend fun feed(
		window: TimeWindow,
		positionMs: Long,
		jump: Boolean,
	) {
		from = if (jump) window.fromMs else positionMs
		until = if (window.more) window.toMs else Long.MAX_VALUE
		lead = min(LEAD_MS, (window.toMs - window.fromMs) / 2)
		// The engine refuses a whole batch for a line that is never on screen.
		val events = window.events.filter { it.durationMs >= 1 }
		if (jump) replace(events) else append(events, positionMs)
	}

	private suspend fun replace(events: List<TrackEvent>) {
		ports.clear()
		if (closed) return
		ports.add(events)
		// Lines were taken away too, so a paused picture needs a redraw even when none came.
		if (!closed) ports.shown()
	}

	private suspend fun append(
		events: List<TrackEvent>,
		positionMs: Long,
	) {
		ports.add(events)
		if (closed) return
		ports.dropBefore(max(0, positionMs))
		if (events.isNotEmpty() && !closed) ports.shown()
	}

	private fun jumpTo(positionMs: Long): WindowRequest =
		WindowRequest(max(0, positionMs), positionMs, jump = true)
}
