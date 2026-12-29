// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import android.content.Context
import android.content.Intent
import android.os.PowerManager
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

// A dismissed media notification sends the stop key. Seen on an emulator: the system sent it with the screen off.
private const val DISMISSED_KEY = "androidx.media3.session.NOTIFICATION_DISMISSED_EVENT_KEY"

// The decision only. Media3's own notification controller does not connect under Robolectric,
// so the whole path (key, service, player) is proven on an emulator.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DismissedNotificationTest {
	private val context: Context = ApplicationProvider.getApplicationContext()

	private fun screenOn(isOn: Boolean) {
		val power = context.getSystemService(PowerManager::class.java)
		shadowOf(power).setIsInteractive(isOn)
	}

	private fun stopKey(isDismissal: Boolean): Intent {
		val intent = Intent(Intent.ACTION_MEDIA_BUTTON)
		if (isDismissal) intent.putExtra(DISMISSED_KEY, true)
		return intent
	}

	private fun isIgnored(
		isDismissal: Boolean = true,
		isAppShown: Boolean,
	): Boolean = context.isDismissalToIgnore(stopKey(isDismissal), isAppShown)

	@Test
	fun aDismissalWithTheScreenOffIsNotTheUsers() {
		screenOn(false)

		assertTrue(isIgnored(isAppShown = false))
		assertTrue(isIgnored(isAppShown = true))
	}

	@Test
	fun clearingAllNotificationsWhileWatchingInTheAppPlaysOn() {
		screenOn(true)

		assertTrue(isIgnored(isAppShown = true))
	}

	@Test
	fun aSwipeWhileTheAppIsAwayStops() {
		screenOn(true)

		assertFalse(isIgnored(isAppShown = false))
	}

	@Test
	fun aStopButtonAlwaysStops() {
		listOf(true, false).forEach { isOn ->
			screenOn(isOn)

			assertFalse(isIgnored(isDismissal = false, isAppShown = true))
			assertFalse(isIgnored(isDismissal = false, isAppShown = false))
		}
	}

	@Test
	fun aStartWithoutAnIntentIsNoDismissal() {
		screenOn(false)

		assertFalse(context.isDismissalToIgnore(null, isAppShown = true))
	}
}
