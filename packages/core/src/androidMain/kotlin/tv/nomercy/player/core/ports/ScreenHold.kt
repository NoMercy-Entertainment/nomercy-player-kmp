// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import tv.nomercy.player.core.player.SettingDefaults

// Holds picture and sound while the screen changes its rate: a panel is black for a
// second while it does, and a film that runs on loses that second.
internal class ScreenHold(
	private val scope: CoroutineScope,
	private val asked: () -> Boolean,
	private val ask: (Boolean) -> Unit,
	private val waiting: () -> Unit,
) {
	// Zero never holds. The change plays out unheld when the screen does not report it in this time.
	var limitMs: Long = DEFAULT_LIMIT_MS

	private var limit: Job? = null
	private var resumes: Boolean = false

	val isHolding: Boolean get() = limit != null

	// What the viewer asked for, which the engine no longer says while it is held.
	val wantsToPlay: Boolean get() = if (isHolding) resumes else asked()

	fun begin() {
		if (limitMs <= 0) return
		if (!isHolding) resumes = asked()
		limit?.cancel()
		limit =
			scope.launch {
				delay(limitMs)
				end()
			}
		if (!resumes) return
		ask(false)
		waiting()
	}

	// True when the hold takes the call, so the engine is not started yet.
	fun play(): Boolean {
		if (!isHolding) return false
		resumes = true
		waiting()
		return true
	}

	// True when the engine stands still already, so it will not tell of this pause itself.
	fun pause(): Boolean {
		val wasWaiting: Boolean = isHolding && resumes
		resumes = false
		return wasWaiting
	}

	// The engine reports buffering and readiness during a hold; the player still waits.
	fun remind(): Boolean {
		if (!isHolding) return false
		if (resumes) waiting()
		return true
	}

	fun end() {
		if (!isHolding) return
		val resume: Boolean = resumes
		drop()
		if (resume) ask(true)
	}

	// The held film is gone: nothing is to start.
	fun drop() {
		limit?.cancel()
		limit = null
		resumes = false
	}

	private companion object {
		const val DEFAULT_LIMIT_MS: Long = SettingDefaults.SCREEN_CHANGE_LIMIT_MS.toLong()
	}
}
