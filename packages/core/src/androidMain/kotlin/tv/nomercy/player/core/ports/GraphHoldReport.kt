// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

/** Says what the effect threads do while the player holds: busy, blocked, or idle without work. */
internal class GraphHoldReport(
	private val stacks: () -> Map<Thread, Array<StackTraceElement>> = Thread::getAllStackTraces,
	private val log: (String) -> Unit,
) {
	private var startedMs: Long? = null
	private var sampledAgain = false

	fun update(
		holding: Boolean,
		nowMs: Long,
		state: () -> String,
	) {
		val started = startedMs
		when {
			holding && started == null -> begin(nowMs, state())
			holding && started != null -> sampleOnceMore(nowMs - started, state)
			started != null -> end(nowMs - started, state())
		}
	}

	private fun begin(
		nowMs: Long,
		state: String,
	) {
		startedMs = nowMs
		sampledAgain = false
		log("hold begins: $state")
		logThreads()
	}

	private fun sampleOnceMore(
		heldMs: Long,
		state: () -> String,
	) {
		if (sampledAgain || heldMs < SECOND_SAMPLE_MS) return
		sampledAgain = true
		log("hold after ${heldMs}ms: ${state()}")
		logThreads()
	}

	private fun end(
		heldMs: Long,
		state: String,
	) {
		startedMs = null
		log("hold ended after ${heldMs}ms: $state")
	}

	private fun logThreads() {
		stacks().filter { (thread, stack) -> drawsPictures(thread, stack) }.forEach { (thread, stack) ->
			val calls = stack.take(MAX_CALLS).joinToString(" < ") { "${it.className.substringAfterLast('.')}.${it.methodName}" }
			log("hold thread ${thread.name} ${thread.state}: $calls")
		}
	}

	private fun drawsPictures(
		thread: Thread,
		stack: Array<StackTraceElement>,
	): Boolean = thread.name.startsWith(EFFECT_THREAD) || stack.any { it.className.startsWith(SUBTITLE_ENGINE) }

	private companion object {
		const val SECOND_SAMPLE_MS = 200L
		const val MAX_CALLS = 14
		const val EFFECT_THREAD = "Effect:"
		const val SUBTITLE_ENGINE = "tv.nomercy.libass"
	}
}
