// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import android.net.wifi.WifiManager
import android.os.Looper
import androidx.media3.common.util.UnstableApi
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowPowerManager
import java.time.Duration
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RestBackgroundLocksAndroidTest {
	private val context = RuntimeEnvironment.getApplication()
	private val wifi = shadowOf(checkNotNull(context.getSystemService(WifiManager::class.java)))
	private val transport = Media3SystemTransport(context, requestForegroundService = { _, _ -> })

	@After
	fun close() {
		transport.release()
		SharedLibrarySession.releaseIfIdle()
	}

	private fun stream() {
		transport.setNowPlaying(NowPlaying(title = "Clouds", isLive = true))
		transport.setPlaybackState(TransportPlaybackState.PLAYING, 0, 1.0)
	}

	// lifetime/cpu-lock
	@Test
	fun theProcessorStaysAwakeOnlyDuringPlayback() {
		assertFalse(ShadowPowerManager.getLatestWakeLock()?.isHeld == true)
		stream()
		val lock = assertNotNull(ShadowPowerManager.getLatestWakeLock())
		assertTrue(lock.isHeld)
		transport.setPlaybackState(TransportPlaybackState.PAUSED, 1000, 1.0)
		assertFalse(lock.isHeld)
		stream()
		assertTrue(lock.isHeld)
		transport.release()
		assertFalse(lock.isHeld)
	}

	// lifetime/network-lock
	@Test
	fun backgroundStreamingHoldsOneWirelessLockUntilPlaybackStops() {
		assertEquals(0, wifi.activeLockCount)
		stream()
		transport.setPlaybackState(TransportPlaybackState.PLAYING, 1000, 1.0)
		assertEquals(1, wifi.activeLockCount)
		transport.setPlaybackState(TransportPlaybackState.STOPPED, 2000, 1.0)
		assertEquals(0, wifi.activeLockCount)
		stream()
		assertEquals(1, wifi.activeLockCount)
		transport.release()
		assertEquals(0, wifi.activeLockCount)
	}

	// lifetime/lock-timeout
	@Test
	fun theProcessorLockExpiresWithoutAnotherPlaybackUpdate() {
		stream()
		val lock = assertNotNull(ShadowPowerManager.getLatestWakeLock())
		assertTrue(lock.isHeld)
		shadowOf(Looper.getMainLooper()).idleFor(PAST_PLAYBACK_LIMIT)
		assertFalse(lock.isHeld)
	}

	// lifetime/network-timeout
	@Test
	fun theWirelessLockExpiresWithoutAnotherPlaybackUpdate() {
		stream()
		assertEquals(1, wifi.activeLockCount)
		shadowOf(Looper.getMainLooper()).idleFor(PAST_PLAYBACK_LIMIT)
		assertEquals(0, wifi.activeLockCount)
	}

	private companion object {
		val PAST_PLAYBACK_LIMIT: Duration = Duration.ofHours(4).plusSeconds(1)
	}
}
