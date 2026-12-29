// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.natives.libmpv

/**
 * The one thread allowed to read mpv's event queue, and what it found.
 *
 * mpv's queue is single-consumer, so this owns it rather than exposing it: a
 * second reader would take events the first needed and the loss would show up
 * as an error that sometimes reports itself.
 *
 * The timeout is what makes parking a thread here safe. `mpv_wait_event` with a
 * finite deadline returns on its own whatever mpv does, so the shutdown path
 * cannot hang on a native call, and [stop] does not have to interrupt a thread
 * that is inside one.
 */
public class MpvEventPump(
	private val mpv: LibMpv,
	private val handle: MpvHandle,
	private val onEndFile: (reason: Int, error: Int) -> Unit,
) {
	@Volatile private var running: Boolean = false

	private val thread: Thread = Thread({ pump() }, "nomercy-mpv-events").apply { isDaemon = true }

	public fun start() {
		running = true
		thread.start()
	}

	/**
	 * Stops reading and returns once the thread is out of the native call.
	 *
	 * Joined with a bound rather than indefinitely: a pump that will not stop
	 * must not be able to hold up releasing the engine, because the thread is a
	 * daemon and the handle underneath it is about to be destroyed either way.
	 */
	public fun stop() {
		running = false
		mpv.mpv_wakeup(handle)
		thread.join(JOIN_MS)
	}

	// A failed event is dropped and the next one read; only mpv's SHUTDOWN ends
	// the loop, or a pump that died silently takes every later error report.
	@Suppress("TooGenericExceptionCaught", "SwallowedException")
	private fun pump() {
		while (running) {
			val keepGoing: Boolean =
				try {
					readOne()
				} catch (failure: RuntimeException) {
					true
				}
			if (!keepGoing) return
		}
	}

	/** False when mpv has shut down and there will be nothing more. */
	private fun readOne(): Boolean {
		val event: MpvEvent.ByReference = mpv.mpv_wait_event(handle, TIMEOUT_SECONDS) ?: return true
		when (event.eventId) {
			MpvEventId.END_FILE -> readEndFile(event)
			LOG_MESSAGE -> readLogLine(event)
			// What the last open said has nothing to do with this one, or with a file that opened.
			MpvEventId.START_FILE, MpvEventId.FILE_LOADED -> onFreshFile()
		}
		return event.eventId != MpvEventId.SHUTDOWN
	}

	// Both are called on this pump's thread, in the order mpv queued them.
	internal var onLogLine: (prefix: String, text: String) -> Unit = { _, _ -> }

	internal var onFreshFile: () -> Unit = {}

	private fun readLogLine(event: MpvEvent.ByReference) {
		val line = MpvLogMessage(event.data ?: return)
		line.read()
		onLogLine(line.prefix, line.text)
	}

	private fun readEndFile(event: MpvEvent.ByReference) {
		val payload: MpvEndFile.ByReference = MpvEndFile.ByReference(event.data ?: return)
		payload.read()
		onEndFile(payload.reason, payload.error)
	}

	private companion object {
		// Long enough that an idle engine costs nothing, short enough that
		// stopping never waits on it noticeably.
		const val TIMEOUT_SECONDS: Double = 0.5
		const val JOIN_MS: Long = 2_000

		// `MPV_EVENT_LOG_MESSAGE` in client.h.
		const val LOG_MESSAGE: Int = 2
	}
}
