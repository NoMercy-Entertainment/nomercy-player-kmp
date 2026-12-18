// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import android.os.Looper
import android.view.View
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AndroidScreenWakeLockTest {
	private val view = View(ApplicationProvider.getApplicationContext())

	private fun idle() = shadowOf(Looper.getMainLooper()).idle()

	@Test
	fun acquiringHoldsTheScreenOnThePlaybackView() =
		runTest {
			val lock = AndroidScreenWakeLock()
			lock.attach(view)
			lock.acquire()
			idle()
			assertTrue(lock.isHeld())
			assertTrue(view.keepScreenOn)
			lock.release()
			idle()
			assertFalse(lock.isHeld())
			assertFalse(view.keepScreenOn)
		}

	@Test
	fun aViewAttachedAfterAcquireIsHeldToo() =
		runTest {
			val lock = AndroidScreenWakeLock()
			lock.acquire()
			lock.attach(view)
			idle()
			assertTrue(view.keepScreenOn)
		}

	@Test
	fun detachingLetsTheScreenSleep() =
		runTest {
			val lock = AndroidScreenWakeLock()
			lock.attach(view)
			lock.acquire()
			lock.detach(view)
			idle()
			assertFalse(view.keepScreenOn)
		}

	@Test
	fun theRealLockIsSupported() {
		assertTrue(AndroidScreenWakeLock().isSupported())
	}
}
