// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.AudioDeviceInfoBuilder
import org.robolectric.shadows.ShadowAudioManager
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SystemAudioCapabilitiesSourceTest {
	private val context: Context = ApplicationProvider.getApplicationContext()
	private val shadow: ShadowAudioManager = shadowOf(context.getSystemService(AudioManager::class.java))
	private val receiver: AudioDeviceInfo =
		AudioDeviceInfoBuilder.newBuilder().setType(AudioDeviceInfo.TYPE_HDMI).build()

	// A platform registration announces the devices already there; let that pass first.
	private fun settle() = shadowOf(Looper.getMainLooper()).idle()

	private fun plugReceiver() {
		shadow.addOutputDevice(receiver, true)
		settle()
	}

	@Test
	fun everyListenerHearsOneRegistrationAndTheRouteChange() {
		val source = SystemAudioCapabilitiesSource(context)
		var first = 0
		var second = 0
		source.listen { first++ }
		source.listen { second++ }
		settle()
		val heardAtStart = first to second

		plugReceiver()

		assertEquals(heardAtStart.first + 1, first)
		assertEquals(heardAtStart.second + 1, second)
	}

	@Test
	fun stoppingUnregistersFromThePlatform() {
		val source = SystemAudioCapabilitiesSource(context)
		var calls = 0
		source.listen { calls++ }
		settle()
		val heardAtStart = calls

		source.stopListening()
		plugReceiver()
		assertEquals(heardAtStart, calls)
	}

	@Test
	fun aPlatformCallbackLeftBehindWouldAnnounceTheRouteTwice() {
		val source = SystemAudioCapabilitiesSource(context)
		source.listen { }
		settle()
		source.stopListening()

		var calls = 0
		source.listen { calls++ }
		settle()
		val heardAtStart = calls

		plugReceiver()

		assertEquals(heardAtStart + 1, calls)
	}
}
