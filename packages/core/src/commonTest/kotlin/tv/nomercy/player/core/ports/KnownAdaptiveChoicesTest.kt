// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.controllers.ComposedPlayer
import tv.nomercy.player.core.stream.MasterPlaylistRewriter
import tv.nomercy.player.testing.FakeVideoBackend
import kotlin.test.Test
import kotlin.test.assertEquals

class KnownAdaptiveChoicesTest {
	private val manifest =
		"""
		#EXTM3U
		#EXT-X-STREAM-INF:BANDWIDTH=1500000,RESOLUTION=960x540,CODECS="avc1.640028"
		middle.m3u8
		#EXT-X-STREAM-INF:BANDWIDTH=3000000,RESOLUTION=1280x720,CODECS="avc1.640028"
		high.m3u8
		#EXT-X-STREAM-INF:BANDWIDTH=64000,CODECS="mp4a.40.2"
		audio.m3u8
		#EXT-X-STREAM-INF:BANDWIDTH=500000,RESOLUTION=640x360,CODECS="avc1.640028"
		low.m3u8
		""".trimIndent()
	private val engine =
		object : FakeVideoBackend() {
			var speed = 5_000_000
			var seconds = 12.0

			override fun bandwidthEstimate(): Int = speed

			override fun buffered(): Double = seconds
		}
	private val driver = AdaptiveLadderDriver(engine)

	init {
		engine.levels =
			MasterPlaylistRewriter.variants(manifest).map { variant ->
				QualityLevel(variant.height, variant.bitrate, variant.codec.orEmpty())
			}
	}

	// quality/variant-list
	@Test
	fun theAvailableHeightsFollowTheMasterPlaylistOrder() =
		runTest {
			val player = ComposedPlayer(engine, video = engine, scope = backgroundScope)
			assertEquals(listOf(540, 720, 360), player.qualityLevels().map { it.height })
		}

	// quality/empty-buffer
	@Test
	fun runningOutOfVideoDropsToTheLowestAvailableBitrate() {
		assertEquals(720, driver.tick()?.height)
		engine.seconds = 0.0
		engine.speed = 2_000_000
		assertEquals(500_000, driver.tick()?.bitrate)
	}

	// quality/rapid-upgrades
	@Test
	fun consecutiveSpeedIncreasesDoNotTriggerBackToBackUpgrades() {
		engine.speed = 800_000
		assertEquals(360, driver.tick()?.height)
		engine.speed = 2_000_000
		assertEquals(540, driver.tick()?.height)
		engine.speed = 5_000_000
		assertEquals(540, driver.tick()?.height)
	}
}
