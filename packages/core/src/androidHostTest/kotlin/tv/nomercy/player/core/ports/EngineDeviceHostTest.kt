// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import android.content.Context
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import tv.nomercy.player.core.device.androidDeviceHost
import kotlin.test.Test
import kotlin.test.assertSame

@androidx.annotation.OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EngineDeviceHostTest {
	private val context: Context = ApplicationProvider.getApplicationContext()

	@Test
	fun bothEnginesTellTheOneHostOfThisApp() {
		val video = ExoPlayerVideoBackend(context)
		val audio = ExoPlayerAudioBackend(context)

		assertSame(androidDeviceHost(context), video.deviceHost)
		assertSame(androidDeviceHost(context), audio.deviceHost)

		video.release()
		audio.release()
	}
}
