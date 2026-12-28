// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import com.sun.jna.Platform
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** The main screen as the system runs it now. */
internal data class DesktopScreen(
	val name: String,
	val width: Int,
	val height: Int,
	val refreshHz: Int,
	val isHdr: Boolean,
)

/** The output that sound goes to now, and the form the system mixes for it. */
internal data class DesktopSoundOutput(
	val name: String?,
	val type: SoundOutputType,
	val mixChannels: Int,
	val mixRateHz: Int,
)

/** What only the system can tell before the first play. Null: not known. */
internal interface DesktopSystem {
	/** For each codec the question covers: whether the graphics chip decodes it. */
	fun chip(): Map<VideoCodec, Boolean>?

	fun screen(): DesktopScreen?

	fun soundOutput(): DesktopSoundOutput?
}

/** A system nobody can ask. */
internal object SilentSystem : DesktopSystem {
	override fun chip(): Map<VideoCodec, Boolean>? = null

	override fun screen(): DesktopScreen? = null

	override fun soundOutput(): DesktopSoundOutput? = null
}

internal fun machineSystem(): DesktopSystem =
	TimedSystem(
		when {
			Platform.isWindows() -> WindowsSystem
			Platform.isLinux() -> LinuxSystem
			else -> SilentSystem
		},
	)

/** Gives every question a limit: a slow or failing system is "not known", never a late or broken film. */
internal class TimedSystem(
	private val system: DesktopSystem,
	private val limitMs: Long = ANSWER_LIMIT_MS,
) : DesktopSystem {
	private val chipQuestion = TimedQuestion(limitMs, system::chip)
	private val screenQuestion = TimedQuestion(limitMs, system::screen)
	private val soundQuestion = TimedQuestion(limitMs, system::soundOutput)

	override fun chip(): Map<VideoCodec, Boolean>? = chipQuestion.ask()

	override fun screen(): DesktopScreen? = screenQuestion.ask()

	override fun soundOutput(): DesktopSoundOutput? = soundQuestion.ask()

	private companion object {
		const val ANSWER_LIMIT_MS: Long = 1500
	}
}

// A thread of its own each time. While a hung one is still out, the question is not asked again.
private class TimedQuestion<Answer : Any>(
	private val limitMs: Long,
	private val question: () -> Answer?,
) {
	@Volatile
	private var out: CompletableFuture<Answer?>? = null

	fun ask(): Answer? {
		if (out?.isDone == false) return null
		val onItsOwnThread = Executor { task -> Thread(task, THREAD_NAME).apply { isDaemon = true }.start() }
		val answer: CompletableFuture<Answer?> = CompletableFuture.supplyAsync({ question() }, onItsOwnThread)
		return try {
			answer.get(limitMs, TimeUnit.MILLISECONDS)
		} catch (_: TimeoutException) {
			out = answer
			null
		} catch (_: ExecutionException) {
			null
		} catch (_: InterruptedException) {
			Thread.currentThread().interrupt()
			null
		}
	}

	private companion object {
		const val THREAD_NAME: String = "nomercy-device-question"
	}
}
