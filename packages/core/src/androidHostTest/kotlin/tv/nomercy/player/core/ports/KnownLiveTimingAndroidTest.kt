// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import androidx.media3.common.Timeline
import androidx.media3.exoplayer.DefaultLivePlaybackSpeedControl
import okhttp3.mockwebserver.MockResponse
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KnownLiveTimingAndroidTest {
	private val feed = LiveFeed()
	private val video = feed.video
	private val player = video.exoPlayer

	@AfterTest
	fun close() = feed.close()

	// live/initial
	@Test
	fun onlyTheFirstPlayStartsAtTheLiveTarget() {
		val timeline = open()
		assertTrue(timeline.defaultPositionMs > RESUME_MS)
		val start = player.currentPosition
		video.pause()
		feed.await { !player.playWhenReady }
		video.currentTime(RESUME_MS / MILLIS_PER_SECOND)
		feed.await { player.currentPosition == RESUME_MS }
		feed.command { video.play() }
		feed.await { player.playWhenReady }
		assertEquals(listOf(timeline.defaultPositionMs, RESUME_MS), listOf(start, player.currentPosition))
	}

	// live/catch-up
	@Test
	fun playbackSpeedsUpWithinTheChosenLimitAndReturnsToNormalNearTheTarget() {
		video.setLiveSync(LiveSyncOptions(maxCatchUpRate = 1.03))
		val control = controller(open())
		val rate = control.getAdjustedPlaybackSpeed(LATE_US, BUFFER_US)
		assertTrue(rate > 1f && rate <= 1.03f, "Catch-up speed was $rate")

		ShadowSystemClock.advanceBy(Duration.ofSeconds(2))
		assertEquals(1f, control.getAdjustedPlaybackSpeed(TARGET_US, BUFFER_US))
	}

	// live/stall-margin live/after-stall
	@Test
	fun repeatedStallsIncreaseTheDelayButNeverBeyondTheAvailableWindow() {
		val timeline = open()
		val control = controller(timeline)
		val original = control.targetLiveOffsetUs
		control.notifyRebuffer()
		val first = control.targetLiveOffsetUs
		assertTrue(first > original)
		repeat(STALLS) { control.notifyRebuffer() }
		val limit = control.targetLiveOffsetUs
		assertTrue(limit > first && limit <= timeline.durationUs, "Delay grew to $limit in a ${timeline.durationUs} window")
		control.notifyRebuffer()
		assertEquals(limit, control.targetLiveOffsetUs)
	}

	// live/manual-rate
	@Test
	fun theViewersSpeedSurvivesFallingBehindAndRefreshingTheLiveWindow() {
		val length = AtomicInteger(INITIAL_SEGMENTS)
		feed.open(segment = feed::sample) { _, _ -> MockResponse().setBody(window(count = length.get())) }
		feed.await { video.isLive() && player.bufferedPosition > 0L }
		val duration = player.duration
		video.playbackRate(0.75)
		feed.await { player.playbackParameters.speed == 0.75f }
		video.currentTime(2.0)
		feed.await { player.currentPosition in RESUME_MS until duration }
		length.incrementAndGet()
		feed.await { player.duration > duration }
		assertEquals(0.75f, player.playbackParameters.speed)
		assertEquals(0.75, video.playbackRate())
	}

	private fun open(): Timeline.Window {
		feed.open { _, _ -> MockResponse().setBody(window()) }
		feed.await { video.isLive() && player.duration > 0L }
		return player.currentTimeline.getWindow(player.currentMediaItemIndex, Timeline.Window())
	}

	private fun controller(timeline: Timeline.Window): DefaultLivePlaybackSpeedControl =
		DefaultLivePlaybackSpeedControl.Builder().build().apply {
			setLiveConfiguration(requireNotNull(timeline.liveConfiguration))
		}

	private companion object {
		const val INITIAL_SEGMENTS = 4
		const val MILLIS_PER_SECOND = 1_000.0
		const val RESUME_MS = 2_000L
		const val STALLS = 100
		const val TARGET_US = 6_000_000L
		const val LATE_US = 12_000_000L
		const val BUFFER_US = 8_000_000L
	}
}
