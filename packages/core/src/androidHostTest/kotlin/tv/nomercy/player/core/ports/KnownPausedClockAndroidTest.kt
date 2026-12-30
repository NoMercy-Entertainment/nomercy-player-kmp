// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import tv.nomercy.player.core.controllers.ComposedPlayer
import tv.nomercy.player.core.events.CoreEvents
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KnownPausedClockAndroidTest {
	// events-and-options/paused-clock
	@Test
	fun pausingStopsThePeriodicTimeUpdatesUntilPlaybackResumes() =
		runTest {
			val engine = ExoPlayerVideoBackend(ApplicationProvider.getApplicationContext(), backgroundScope)
			val player = ComposedPlayer(engine, scope = backgroundScope)
			val times = mutableListOf<Double>()
			player.on(CoreEvents.Time) { times += it.time }
			player.setup()
			try {
				engine.engineListener.onIsPlayingChanged(true)
				advanceTimeBy(1_000)
				assertTrue(times.isNotEmpty())
				engine.engineListener.onIsPlayingChanged(false)
				val paused = times.toList()
				advanceTimeBy(2_000)
				assertEquals(paused, times)
				engine.engineListener.onIsPlayingChanged(true)
				advanceTimeBy(1_000)
				assertTrue(times.size > paused.size)
			} finally {
				player.dispose()
			}
		}
}
