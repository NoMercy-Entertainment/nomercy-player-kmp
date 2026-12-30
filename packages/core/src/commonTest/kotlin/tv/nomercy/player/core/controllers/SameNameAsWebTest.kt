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
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.core.ports.ExternalPlayback
import tv.nomercy.player.core.ports.ExternalPlaybackState
import tv.nomercy.player.core.ports.ExternalRoute
import tv.nomercy.player.core.ports.QualityLevel
import tv.nomercy.player.core.ports.RouteKind
import tv.nomercy.player.core.ports.fakes.FakeExternalPlayback
import tv.nomercy.player.testing.FakeMediaBackend
import tv.nomercy.player.testing.FakeVideoBackend
import tv.nomercy.player.testing.TestItem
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
	private val target = CastTarget(id = "airplay", name = "AirPlay", kind = "airplay")
	private val speaker = ExternalRoute("speaker", "Kitchen", RouteKind.AIRPLAY)
	private val external = FakeExternalPlayback()
	private val backend = RoutingBackend(external)
	private val first = TestItem("first", "https://example.com/first.mp3")
	private val second = TestItem("second", "https://example.com/second.mp3")

	private suspend fun ComposedPlayer.routeMusic() {
		setup()
		queue(listOf(first, second))
		play()
		assertTrue(transferTo(target))
		external.routeChanged(speaker)
	}

	// casting/route-active
	@Test
	fun theAirPlayPickerReopensWhileTheSpeakerKeepsPlaying() =
		runTest {
			val player = ComposedPlayer(backend, scope = backgroundScope)
			player.routeMusic()
			assertEquals(1, external.pickerShown)

			assertTrue(player.transferTo(target))

			assertEquals(2, external.pickerShown)
			assertEquals(ExternalPlaybackState.Available(true, speaker), external.state.value)
			assertEquals(PlayState.PLAYING, player.playState())
		}

	// casting/airplay-return
	@Test
	fun leavingAirPlayKeepsThePositionReachedOnTheSpeaker() =
		runTest {
			val player = ComposedPlayer(backend, scope = backgroundScope)
			player.routeMusic()
			backend.currentTimeValue = 37.5
			backend.fire(CanonicalBackendEvent.TIME_UPDATE)

			external.routeChanged(null)
			testScheduler.runCurrent()

			assertEquals(37.5, player.time())
			assertEquals(PlayState.PLAYING, player.playState())
			assertEquals(listOf(first.url), backend.loadedUrls)
		}

	// casting/airplay-source-change
	@Test
	fun aLateAirPlayDisconnectLeavesTheReplacementPlaying() =
		runTest {
			val player = ComposedPlayer(backend, scope = backgroundScope)
			player.routeMusic()
			player.item(second.id)
			testScheduler.runCurrent()
			assertEquals(second.url, backend.loadedUrls.last())

			external.routeChanged(null)
			testScheduler.runCurrent()

			assertEquals(second.id, player.item()?.id)
			assertEquals(second.url, backend.loadedUrls.last())
			assertEquals(PlayState.PLAYING, player.playState())
		}

	@Test
	fun theRefusedRenditionsAreLeftOutUnlessAskedFor() {
		val video = FakeVideoBackend().apply { levels = listOf(PLAYABLE, REFUSED) }
		val player = ComposedPlayer(backend = video, video = video)

		assertEquals(listOf(PLAYABLE), player.qualityLevels())
		assertEquals(listOf(PLAYABLE, REFUSED), player.qualityLevels(includeUnsupported = true))
	}
}
