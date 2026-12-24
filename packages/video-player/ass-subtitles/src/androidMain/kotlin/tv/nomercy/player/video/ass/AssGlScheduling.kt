// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ass

import android.os.Process

// Media3 uses a dedicated GL thread here. Keep surface submission responsive when other CPU work
// competes with the decoder. Never lower an existing priority or change the Android main thread.
internal class AssGlScheduling(
	private val threadId: () -> Int = { Process.myTid() },
	private val processId: () -> Int = { Process.myPid() },
	private val priority: (Int) -> Int = { Process.getThreadPriority(it) },
	private val setPriority: (Int, Int) -> Unit = { thread, value -> Process.setThreadPriority(thread, value) },
) {
	private var original: Pair<Int, Int>? = null

	fun start() {
		val id = threadId()
		if (original != null || id == processId()) return
		try {
			val current = priority(id)
			if (current > Process.THREAD_PRIORITY_DISPLAY) {
				setPriority(id, Process.THREAD_PRIORITY_DISPLAY)
				original = id to current
			}
		} catch (_: SecurityException) {
			// Some devices do not allow applications to raise thread priority.
		}
	}

	fun stop() {
		val (id, value) = original ?: return
		original = null
		if (id != threadId() || priority(id) != Process.THREAD_PRIORITY_DISPLAY) return
		try {
			setPriority(id, value)
		} catch (_: SecurityException) {
			// The thread may have lost permission since configure().
		}
	}
}
