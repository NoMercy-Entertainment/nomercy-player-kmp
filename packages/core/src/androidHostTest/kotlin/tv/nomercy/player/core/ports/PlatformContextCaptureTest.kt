// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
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
	fun whatIsInstalledStays() {
		val chosen = PlatformContext(application)
		PlatformEnvironment.install(chosen)

		ExoPlayerVideoBackend(application)

		assertSame(chosen, PlatformEnvironment.requireContext())
	}
}
