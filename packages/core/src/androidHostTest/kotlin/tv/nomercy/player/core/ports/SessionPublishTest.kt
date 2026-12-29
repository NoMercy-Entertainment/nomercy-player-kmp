// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import android.os.Looper
import androidx.media3.common.Player
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SessionPublishTest {
	private fun loaded(): TransportSimpleBasePlayer {
		val bridge = TransportSimpleBasePlayer(updateWindowMs = 0)
		bridge.setNowPlaying(NowPlaying(title = "Test clip", durationMs = 60_000))
		return bridge
	}

	@Test
	fun aPauseFromAWorkerThreadReachesTheSession() {
		val bridge = loaded()
		bridge.setPlayback(TransportPlaybackState.PLAYING, 0)

		var failure: Throwable? = null
		thread {
			failure = runCatching { bridge.setPlayback(TransportPlaybackState.PAUSED, 0) }.exceptionOrNull()
		}.join()
		shadowOf(Looper.getMainLooper()).idle()

		assertNull(failure)
		assertFalse(bridge.playWhenReady)
	}

	@Test
	fun aPlayThatStillWaitsForDataIsToldAsBuffering() {
		val bridge = loaded()
		bridge.setPlayback(TransportPlaybackState.PAUSED, 0)

		bridge.setPlayback(TransportPlaybackState.PLAYING, 0, 0.0)

		assertTrue(bridge.playWhenReady)
		assertEquals(Player.STATE_BUFFERING, bridge.playbackState)
	}
}
