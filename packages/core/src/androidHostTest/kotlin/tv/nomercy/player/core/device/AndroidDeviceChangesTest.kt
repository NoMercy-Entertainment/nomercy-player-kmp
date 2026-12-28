// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import android.app.Application
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.AudioDeviceInfoBuilder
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
	private val audio: AudioManager = context.getSystemService(AudioManager::class.java)
	private val speaker: AudioDeviceInfo =
		AudioDeviceInfoBuilder.newBuilder().setType(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER).build()

	private fun heatTheDevice() = shadowOf(power).setCurrentThermalStatus(PowerManager.THERMAL_STATUS_SEVERE)

	private fun savePower() = context.sendBroadcast(Intent(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))

	private fun fillTheMemory() = (context as Application).onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)

	private fun changeTheScreen() = ShadowDisplayManager.changeDisplay(0, "w800dp-h600dp")

	private fun changeTheOutput() = shadowOf(audio).addOutputDevice(speaker, true)

	private fun turnSurroundOff() {
		Settings.Global.putInt(context.contentResolver, SURROUND_KEY, 1)
		context.contentResolver.notifyChange(Settings.Global.getUriFor(SURROUND_KEY), null)
	}

	private fun turnMonoOn() {
		Settings.System.putInt(context.contentResolver, MONO_KEY, 1)
		context.contentResolver.notifyChange(Settings.System.getUriFor(MONO_KEY), null)
	}

	private inner class Listener(
		scope: CoroutineScope,
	) {
		private var announced = 0
		private val changes = AndroidDeviceChanges(context) { SystemAudioCapabilitiesSource(context) }
		private val collector: Job = scope.launch { changes.changes().collect { announced++ } }

		fun hears(change: () -> Unit): Boolean {
			shadowOf(Looper.getMainLooper()).idle()
			val before: Int = announced
			change()
			shadowOf(Looper.getMainLooper()).idle()
			return announced > before
		}

		fun stop() = collector.cancel()
	}

	@Test
	fun everyChangeOfTheDeviceIsAnnouncedUntilTheCollectorStops() =
		runTest(UnconfinedTestDispatcher()) {
			val listener = Listener(this)

			assertTrue(listener.hears(::heatTheDevice), "heat")
			assertTrue(listener.hears(::savePower), "power saving")
			assertTrue(listener.hears(::changeTheScreen), "screen")
			assertTrue(listener.hears(::fillTheMemory), "memory")

			listener.stop()
			assertEquals(false, listener.hears(::fillTheMemory))
			assertEquals(false, listener.hears(::savePower))
			assertEquals(emptySet(), shadowOf(power).thermalStatusListeners.toSet())
		}

	@Test
	fun anotherOutputIsAnnouncedUntilTheCollectorStops() =
		runTest(UnconfinedTestDispatcher()) {
			val listener = Listener(this)
			assertTrue(listener.hears(::changeTheOutput))

			listener.stop()
			assertEquals(false, listener.hears(::changeTheOutput))
		}

	@Test
	fun theSurroundSettingIsAnnouncedUntilTheCollectorStops() =
		runTest(UnconfinedTestDispatcher()) {
			val listener = Listener(this)
			assertTrue(listener.hears(::turnSurroundOff))

			listener.stop()
			assertEquals(false, listener.hears(::turnSurroundOff))
		}

	@Test
	fun theMonoSettingIsAnnouncedUntilTheCollectorStops() =
		runTest(UnconfinedTestDispatcher()) {
			val listener = Listener(this)
			assertTrue(listener.hears(::turnMonoOn))

			listener.stop()
			assertEquals(false, listener.hears(::turnMonoOn))
		}

	@Test
	@Config(sdk = [34], shadows = [AnnouncingAudioManager::class, AnnouncingSpatializer::class])
	fun spatialSoundThatIsTurnedOnIsAnnouncedUntilTheCollectorStops() =
		runTest(UnconfinedTestDispatcher()) {
			val platform: AnnouncingSpatializer = Shadow.extract(audio.spatializer)
			val listener = Listener(this)
			assertTrue(listener.hears { platform.turnOn(audio.spatializer) })

			listener.stop()
			assertEquals(0, platform.listenerCount)
		}

	@Test
	@Config(sdk = [34], shadows = [AnnouncingAudioManager::class, AnnouncingSpatializer::class])
	fun aCallIsAnnouncedUntilTheCollectorStops() =
		runTest(UnconfinedTestDispatcher()) {
			val listener = Listener(this)
			assertTrue(listener.hears { audio.mode = AudioManager.MODE_IN_CALL })

			listener.stop()
			assertEquals(0, Shadow.extract<AnnouncingAudioManager>(audio).listenerCount)
		}

	@Test
	@Config(sdk = [34], shadows = [AnnouncingAudioManager::class, AnnouncingSpatializer::class])
	fun anotherMixerIsAnnouncedUntilTheCollectorStops() =
		runTest(UnconfinedTestDispatcher()) {
			val platform: AnnouncingAudioManager = Shadow.extract(audio)
			val listener = Listener(this)
			assertTrue(listener.hears { platform.changeTheMixer(speaker) })

			listener.stop()
			assertEquals(0, platform.listenerCount)
		}
}
