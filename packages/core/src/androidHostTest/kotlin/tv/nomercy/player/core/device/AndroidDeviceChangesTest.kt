// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import android.content.Context
import android.content.Intent
import android.os.Looper
import android.os.PowerManager
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDisplayManager
import tv.nomercy.player.core.ports.SystemAudioCapabilitiesSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class AndroidDeviceChangesTest {
	private val context: Context = ApplicationProvider.getApplicationContext()
	private val power: PowerManager = context.getSystemService(PowerManager::class.java)

	private fun heatTheDevice() = shadowOf(power).setCurrentThermalStatus(PowerManager.THERMAL_STATUS_SEVERE)

	private fun savePower() = context.sendBroadcast(Intent(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))

	private fun changeTheScreen() = ShadowDisplayManager.changeDisplay(0, "w800dp-h600dp")

	@Test
	fun everyChangeOfTheDeviceIsAnnouncedUntilTheCollectorStops() =
		runTest(UnconfinedTestDispatcher()) {
			var announced = 0
			val changes = AndroidDeviceChanges(context) { SystemAudioCapabilitiesSource(context) }
			val collector: Job = launch { changes.changes().collect { announced++ } }

			fun isAnnounced(change: () -> Unit): Boolean {
				val before: Int = announced
				change()
				shadowOf(Looper.getMainLooper()).idle()
				return announced > before
			}

			assertTrue(isAnnounced(::heatTheDevice), "heat")
			assertTrue(isAnnounced(::savePower), "power saving")
			assertTrue(isAnnounced(::changeTheScreen), "screen")

			collector.cancel()
			assertEquals(false, isAnnounced(::savePower))
			assertEquals(emptySet(), shadowOf(power).thermalStatusListeners.toSet())
		}
}
