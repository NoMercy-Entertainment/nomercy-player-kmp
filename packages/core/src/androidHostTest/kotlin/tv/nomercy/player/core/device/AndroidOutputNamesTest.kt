// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import android.content.Context
import android.hardware.display.DeviceProductInfo
import android.hardware.display.DisplayManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.view.Display
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.AudioDeviceInfoBuilder
import org.robolectric.shadows.ShadowDisplay
import org.robolectric.shadows.ShadowDisplayManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

/** A screen that tells its maker and model. */
@Implements(Display::class)
class NamedDisplay : ShadowDisplay() {
	var product: DeviceProductInfo? = null

	@Implementation(minSdk = 31)
	fun getDeviceProductInfo(): DeviceProductInfo? = product
}

/** What was measured on one television or receiver says nothing about the next one. */
@RunWith(RobolectricTestRunner::class)
class AndroidOutputNamesTest {
	private val context: Context = ApplicationProvider.getApplicationContext()
	private val manager: AudioManager = context.getSystemService(AudioManager::class.java)
	private val host = AndroidDeviceHost(context, newSink = { SurroundReceiver(emptySet()) })

	private fun connect(vararg types: Int) =
		shadowOf(manager).setOutputDevices(
			types.map { type -> AudioDeviceInfoBuilder.newBuilder().setType(type).build() },
		)

	private fun television(productId: String) =
		DeviceProductInfo("Television", "ABC", productId, 2024, DeviceProductInfo.CONNECTION_TO_SINK_DIRECT)

	@Test
	@Config(sdk = [34], shadows = [NamedDisplay::class])
	fun aTelevisionOfTheSameSizeAndAnotherModelHasAnotherName() {
		val displays: DisplayManager = context.getSystemService(DisplayManager::class.java)
		val shown: NamedDisplay = Shadow.extract(displays.getDisplay(Display.DEFAULT_DISPLAY))
		shown.product = television("1001")
		val first: String? = host.outputNames().screen

		shown.product = television("1001")
		assertEquals(first, host.outputNames().screen)
		shown.product = television("1002")
		assertNotEquals(first, host.outputNames().screen)
	}

	@Test
	@Config(sdk = [30])
	fun belowAndroid12AScreenIsNamedByItsSizes() {
		val before: String? = host.outputNames().screen
		assertEquals(before, host.outputNames().screen)

		ShadowDisplayManager.changeDisplay(0, "w800dp-h600dp")
		assertNotEquals(before, host.outputNames().screen)
	}

	@Test
	@Config(sdk = [31], shadows = [StereoOutput::class])
	fun aReceiverThatIsConnectedChangesTheNameWhenNobodyTellsWhichOutputPlays() {
		connect(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
		val speaker: String? = host.outputNames().sound
		connect(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, AudioDeviceInfo.TYPE_HDMI)
		val receiver: String? = host.outputNames().sound

		assertNotEquals(speaker, receiver)
		assertEquals(receiver, host.outputNames().sound)
	}
}
