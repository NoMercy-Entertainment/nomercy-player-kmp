// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import android.os.Handler
import android.os.HandlerThread
import java.util.concurrent.AbstractExecutorService
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit

/**
 * The GL thread of one effect graph. A SurfaceTexture reports its pictures on the looper of the
 * thread that made it, and on the app's main thread when that thread has none.
 */
internal class EffectThread : AbstractExecutorService() {
	private val thread = HandlerThread("Effect:GlThread").apply { start() }
	private val handler = Handler(thread.looper)

	@Volatile
	private var ending = false

	override fun execute(command: Runnable) {
		if (!handler.post(command)) throw RejectedExecutionException("the effect thread has ended")
	}

	override fun shutdown() {
		ending = true
		thread.quitSafely()
	}

	override fun shutdownNow(): List<Runnable> {
		ending = true
		thread.quit()
		return emptyList()
	}

	override fun isShutdown(): Boolean = ending

	override fun isTerminated(): Boolean = ending && !thread.isAlive

	override fun awaitTermination(
		timeout: Long,
		unit: TimeUnit,
	): Boolean {
		thread.join(unit.toMillis(timeout))
		return isTerminated
	}
}
