// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import android.content.Context
import android.content.pm.PackageManager
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EngineFrameRateStrategyTest {
	private val context: Context = ApplicationProvider.getApplicationContext()
	private val capabilities: AudioCapabilitiesSource = SystemAudioCapabilitiesSource(context)

	private fun asTelevision() {
		shadowOf(context.packageManager).setSystemFeature(PackageManager.FEATURE_LEANBACK, true)
	}

	private fun engine(): ExoEngine {
		val built =
			buildEngine(
				context = context,
				auth = AuthHeaders(),
				selector = LineTrackSelector(context, LineMeter(DefaultBandwidthMeter.Builder(context).build(), { 0 })),
				audioCapabilities = capabilities,
			)
		shadowOf(Looper.getMainLooper()).idle()
		return built
	}

	@Test
	fun everyEngineOfATelevisionLeavesTheFrameRateToTheHandshake() {
		asTelevision()
		val onScreen = engine()
		val standby = engine()

		assertEquals(C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF, onScreen.player.videoChangeFrameRateStrategy)
		assertEquals(C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF, standby.player.videoChangeFrameRateStrategy)
	}

	@Test
	fun aPhoneKeepsMedia3sOwnRequest() {
		assertEquals(
			C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_ONLY_IF_SEAMLESS,
			engine().player.videoChangeFrameRateStrategy,
		)
	}
}
