// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import tv.nomercy.player.core.device.ReasonCode
import tv.nomercy.player.core.stream.MasterPlaylistRewriter
import tv.nomercy.player.testing.FakeVideoBackend
import kotlin.test.Test
import kotlin.test.assertEquals

class SourceSelectionTest {
	// picture/same-reason-name
	@Test
	fun decodeAndOutputProtectionFailuresUseTheWebReasonCodes() {
		assertEquals("measured_decode_error", ReasonCode.MEASURED_DECODE_ERROR.id)
		assertEquals("screen_hdcp_missing", ReasonCode.SCREEN_HDCP_MISSING.id)
	}

	// picture/bad-rung-removed
	@Test
	fun malformedResolutionLeavesOnlyThePlayableVariantAndItsAddress() {
		val manifest =
			"""
			#EXTM3U
			#EXT-X-STREAM-INF:BANDWIDTH=4000000,RESOLUTION=1920xbroken,CODECS="avc1.640028"
			broken.m3u8
			#EXT-X-STREAM-INF:BANDWIDTH=1500000,RESOLUTION=960x540,CODECS="avc1.640028"
			playable.m3u8
			""".trimIndent()

		val offered = MasterPlaylistRewriter.variants(manifest)
		val allowed = MasterPlaylistRewriter.rewrite(manifest, offered)

		assertEquals(listOf(540), offered.map { it.height })
		assertEquals(listOf("playable.m3u8"), allowed.lines().filter { it.endsWith(".m3u8") })
		assertEquals(offered, MasterPlaylistRewriter.variants(allowed))
	}

	// picture/offer-still-adapts
	@Test
	fun automaticQualityStepsDownWithinTheAllowedVersions() {
		val low = QualityLevel(360, 500_000, "avc1")
		val high = QualityLevel(720, 2_500_000, "avc1")
		val excluded = QualityLevel(1080, 5_000_000, "avc1", supported = false)
		val backend =
			object : FakeVideoBackend() {
				var speed = 15_000_000

				override fun bandwidthEstimate(): Int = speed

				override fun buffered(): Double = 10.0
			}
		backend.levels = listOf(low, high, excluded)
		val driver = AdaptiveLadderDriver(backend)

		assertEquals(high, driver.tick())
		backend.speed = 800_000
		assertEquals(low, driver.tick())
		assertEquals(low, backend.quality())
	}
}
