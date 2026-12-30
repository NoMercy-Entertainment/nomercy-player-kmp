// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import androidx.media3.exoplayer.DefaultLivePlaybackSpeedControl
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RestLiveDelayAndroidTest {
	private val control = DefaultLivePlaybackSpeedControl.Builder().build()

	// live/catch-up (both reports)
	@Test
	fun aDelayedStreamSpeedsUpOnlyUntilItIsBackOnTarget() {
		follow(LiveSyncOptions())
		val rate = speed(9.0)
		assertTrue(rate > 1f && rate <= 1.05f, "late rate $rate")
		assertEquals(1f, speed(6.0))
	}

	// live/target
	@Test
	fun theClockSettlesAtTheDistanceTheViewerRequested() {
		follow(LiveSyncOptions(targetLatency = 3.0))
		var distance = 5.0
		// In one second the edge advances one second and playback advances by the delivered rate.
		repeat(120) { distance += 1.0 - speed(distance) }
		assertEquals(3.0, distance, 0.05)
		assertEquals(1f, speed(distance))
	}

	// live/restore-rate
	@Test
	fun disablingCatchUpOnTheNextItemClearsTheSpeedCorrection() {
		follow(LiveSyncOptions())
		assertTrue(speed(9.0) > 1f)
		follow(LiveSyncOptions(maxCatchUpRate = 1.0))
		assertEquals(1f, speed(9.0))
	}

	// live/starved
	@Test
	fun anEmptyBufferStopsTheSpeedCorrection() {
		follow(LiveSyncOptions())
		assertTrue(speed(9.0) > 1f)
		control.notifyRebuffer()
		assertEquals(1f, speed(9.0, buffered = 0))
	}

	private fun follow(options: LiveSyncOptions) {
		val item = followingItem("https://example.com/live.m3u8", options)
		control.setLiveConfiguration(item.liveConfiguration)
	}

	private fun speed(
		distance: Double,
		buffered: Long = 8_000_000,
	): Float {
		ShadowSystemClock.advanceBy(Duration.ofSeconds(1))
		return control.getAdjustedPlaybackSpeed((distance * 1_000_000).toLong(), buffered)
	}
}
