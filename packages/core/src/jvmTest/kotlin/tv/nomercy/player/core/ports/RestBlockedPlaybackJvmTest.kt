// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import kotlinx.coroutines.runBlocking
import tv.nomercy.player.core.player.RecoveryLimits
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class RestBlockedPlaybackJvmTest {
	private val waiting = CountDownLatch(1)
	private val resume = CountDownLatch(1)
	private val decoder =
		FakeLibMpv(nextEvent = {
			waiting.countDown()
			resume.await(SAFETY_LIMIT_SECONDS, TimeUnit.SECONDS)
			null
		})

	// errors/blocked-thread
	@Test
	fun aTimeoutReachesTheAppWhileTheEngineIsStillBlocked() {
		val errors = LinkedBlockingQueue<Any>()
		val engine = MpvVideoBackend(decoder.library, witness = null)
		try {
			engine.useRecoveryLimits { RecoveryLimits().apply { silentPieceSeconds = 1 } }
			engine.on(CanonicalBackendEvent.ERROR) { failure -> failure?.let(errors::add) }
			runBlocking { engine.load("movie.mkv", LoadOptions()) }
			assertTrue(waiting.await(DEADLINE_SECONDS, TimeUnit.SECONDS))
			val error = assertIs<EngineFailure>(errors.poll(DEADLINE_SECONDS, TimeUnit.SECONDS))
			assertEquals("core:network/stalled", error.code)
			assertEquals(1L, resume.count)
		} finally {
			resume.countDown()
			engine.release()
		}
	}

	// lifetime/blocked-release
	@Test
	fun closingABlockedSessionReturnsWithAnIdlePlayer() {
		val engine = MpvVideoBackend(decoder.library, witness = null)
		val worker = Executors.newSingleThreadExecutor()
		try {
			runBlocking { engine.load("movie.mkv", LoadOptions()) }
			assertTrue(waiting.await(DEADLINE_SECONDS, TimeUnit.SECONDS))
			val closed =
				worker.submit<BackendState> {
					engine.release()
					engine.state()
				}
			assertEquals(BackendState.IDLE, closed.get(DEADLINE_SECONDS, TimeUnit.SECONDS))
			assertEquals(1L, resume.count)
		} finally {
			resume.countDown()
			worker.shutdown()
			assertTrue(worker.awaitTermination(DEADLINE_SECONDS, TimeUnit.SECONDS))
			engine.release()
		}
	}

	private companion object {
		const val DEADLINE_SECONDS = 6L
		const val SAFETY_LIMIT_SECONDS = 20L
	}
}
