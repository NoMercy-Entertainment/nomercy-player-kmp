// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import android.app.Activity
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import tv.nomercy.player.core.controllers.ComposedPlayer
import tv.nomercy.player.core.plugins.audio.BecomingNoisyReceiver
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame

/** A second process of an app runs no startup initializer: the Context the app gives has to do. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlatformContextCaptureTest {
	private val application: Context = ApplicationProvider.getApplicationContext()

	@After
	fun tearDown() = PlatformEnvironment.reset()

	@Test
	fun aVideoEngineBuiltWithAContextInstallsIt() {
		PlatformEnvironment.reset()

		ExoPlayerVideoBackend(application)

		assertSame(application, PlatformEnvironment.requireContext().androidContext)
	}

	@Test
	fun anAudioEngineBuiltWithAContextInstallsIt() {
		PlatformEnvironment.reset()

		ExoPlayerAudioBackend(application)

		assertSame(application, PlatformEnvironment.requireContext().androidContext)
	}

	@Test
	fun playersWithoutAnInstalledContextKeepSeparateInMemorySettings() =
		runTest {
			PlatformEnvironment.reset()
			val first = ComposedPlayer(scope = backgroundScope)
			val second = ComposedPlayer(scope = backgroundScope)

			first.rootStorage.set("subtitle-language", "nld")

			assertEquals("nld", first.rootStorage.get("subtitle-language"))
			assertNull(second.rootStorage.get("subtitle-language"))
			assertFalse(PlatformEnvironment.isInstalled())
		}

	@Test
	fun everyPublicCallThatTakesAContextInstallsIt() {
		val calls: Map<String, () -> Unit> =
			mapOf(
				"network monitor" to { AndroidNetworkMonitor(application) },
				"audio focus port" to { AndroidAudioFocusPort(application) },
				"renderers factory" to { AudioPassthroughRenderersFactory.create(application, isTvForm = false) },
				"buffer config" to { bufferConfigForDevice(application) },
				"display" to { androidDisplayIsHdr(application) },
				"noisy receiver" to { BecomingNoisyReceiver {}.apply { register(application) }.unregister() },
			)

		val missed: List<String> =
			calls
				.filter { (_, call) ->
					PlatformEnvironment.reset()
					call()
					!PlatformEnvironment.isInstalled()
				}.keys
				.toList()

		assertEquals(emptyList(), missed)
	}

	@Test
	fun aCapturedContextAlsoSeesTheAppGoToTheBackground() {
		PlatformEnvironment.reset()
		ExoPlayerVideoBackend(application)
		val activity = Robolectric.buildActivity(Activity::class.java).setup()

		activity.pause().stop()

		assertFalse(ApplicationVisibility.isVisible())
	}

	@Test
	fun whatIsInstalledStays() {
		val chosen = PlatformContext(application)
		PlatformEnvironment.install(chosen)

		ExoPlayerVideoBackend(application)

		assertSame(chosen, PlatformEnvironment.requireContext())
	}
}
