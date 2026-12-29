// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import kotlinx.coroutines.runBlocking
import tv.nomercy.player.core.controllers.ComposedPlayer
import tv.nomercy.player.core.player.PlayerConfig
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals

private const val DEADLINE_MS: Long = 5_000L
private const val STALLED: String = "core:network/stalled"

/** The app's `recoveryLimits.silentPieceSeconds` is the wait the desktop engine keeps. */
class MpvSilentPieceLimitTest {
	private val errors: MutableList<Any?> = CopyOnWriteArrayList()

	private fun silent(): FakeLibMpv =
		FakeLibMpv(
			nextEvent = {
				TimeUnit.MILLISECONDS.sleep(20)
				null
			},
		)

	private fun oneSecond(): PlayerConfig = PlayerConfig().apply { recoveryLimits.silentPieceSeconds = 1 }

	private fun firstError(): String? {
		val deadline: Long = System.currentTimeMillis() + DEADLINE_MS
		while (errors.isEmpty() && System.currentTimeMillis() < deadline) Thread.onSpinWait()
		return (errors.firstOrNull() as? EngineFailure)?.code
	}

	@Test
	fun aVideoEngineWaitsAsLongAsTheAppSays() {
		val engine = MpvVideoBackend(silent().library, witness = null)
		engine.on(CanonicalBackendEvent.ERROR) { errors += it }

		runBlocking {
			ComposedPlayer(backend = engine).setup(oneSecond())
			engine.load("film.mkv", LoadOptions())
		}

		assertEquals(STALLED, firstError())
		engine.release()
	}

	@Test
	fun anAudioEngineWaitsAsLongAsTheAppSays() {
		val engine = MpvAudioBackend { MpvVideoBackend(silent().library, witness = null) }
		engine.on(CanonicalBackendEvent.ERROR) { errors += it }

		runBlocking {
			ComposedPlayer(backend = engine).setup(oneSecond())
			engine.load("song.flac", LoadOptions())
		}

		assertEquals(STALLED, firstError())
		engine.release()
	}
}
