// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.device.ReasonCode
import tv.nomercy.player.core.events.CastTarget
import tv.nomercy.player.core.ports.ExternalPlayback
import tv.nomercy.player.core.ports.QualityLevel
import tv.nomercy.player.core.ports.fakes.FakeExternalPlayback
import tv.nomercy.player.testing.FakeMediaBackend
import tv.nomercy.player.testing.FakeVideoBackend
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private class RoutingBackend(
	val external: FakeExternalPlayback,
) : FakeMediaBackend() {
	override fun externalPlayback(): ExternalPlayback = external
}

private val PLAYABLE = QualityLevel(height = 1080, bitrate = 5_000_000, codec = "avc1")
private val REFUSED =
	QualityLevel(
		height = 2160,
		bitrate = 20_000_000,
		codec = "dvh1",
		supported = false,
		refusal = ReasonCode.VIDEO_CODEC_MISSING,
	)

class SameNameAsWebTest {
	@Test
	fun anAirplayTargetShowsThePlatformPicker() =
		runTest {
			val external = FakeExternalPlayback()
			val player = ComposedPlayer(backend = RoutingBackend(external))
			player.setup()

			val accepted: Boolean = player.transferTo(CastTarget(id = "airplay", name = "AirPlay", kind = "airplay"))

			assertTrue(accepted)
			assertEquals(1, external.pickerShown)
		}

	@Test
	fun theRefusedRenditionsAreLeftOutUnlessAskedFor() {
		val video = FakeVideoBackend().apply { levels = listOf(PLAYABLE, REFUSED) }
		val player = ComposedPlayer(backend = video, video = video)

		assertEquals(listOf(PLAYABLE), player.qualityLevels())
		assertEquals(listOf(PLAYABLE, REFUSED), player.qualityLevels(includeUnsupported = true))
	}
}
