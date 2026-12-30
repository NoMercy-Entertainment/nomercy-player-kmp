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
import tv.nomercy.player.core.device.SourceContainer
import tv.nomercy.player.core.device.SourceEvents
import tv.nomercy.player.core.device.SourceOffer
import tv.nomercy.player.core.device.SourceVersion
import tv.nomercy.player.core.device.VideoCodec
import tv.nomercy.player.core.device.VideoFacts
import tv.nomercy.player.core.drm.DrmConfig
import tv.nomercy.player.core.drm.DrmScheme
import tv.nomercy.player.core.drm.HdcpLevel
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.PlayerErrorEvent
import tv.nomercy.player.core.media.PlaylistItem
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.core.ports.EngineFailure
import tv.nomercy.player.core.ports.LoadOptions
import tv.nomercy.player.testing.FakeVideoBackend
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class RestProtectedSourcesTest {
	private class Film(
		override val offer: SourceOffer,
	) : PlaylistItem {
		override val id = "film"
		override val url = ""
		override val title = "The Crossing"
	}

	private class Screen : FakeVideoBackend() {
		var address = ""

		override suspend fun load(
			url: String,
			opts: LoadOptions,
		) {
			address = url
			super.load(url, opts)
		}
	}

	// protection/alternate
	@Test
	fun anUnsupportedSystemStillLetsTheSameFilmPlayWithAnotherSystem() =
		checkPlayback(
			version(2160) to DrmConfig(DrmScheme.PLAYREADY),
			version(720) to DrmConfig(DrmScheme.AES_128),
		)

	// protection/output-alternative
	@Test
	fun aRestrictedScreenResumesOnTheRenditionItsOutputAllows() =
		checkPlayback(
			version(2160) to restricted,
			version(1080) to restricted,
			version(720) to DrmConfig(DrmScheme.WIDEVINE, hdcpRequired = HdcpLevel.TYPE_0),
		)

	private val restricted = DrmConfig(DrmScheme.WIDEVINE, hdcpRequired = HdcpLevel.TYPE_1)

	private fun version(height: Int) =
		SourceVersion(
			"v:$height",
			"https://example.com/$height.m3u8",
			SourceContainer.HLS_FMP4,
			video = VideoFacts(VideoCodec.H264, height * 16 / 9, height),
		)

	// The engine learns the key system and output policy from the selected stream.
	private fun refusal(config: DrmConfig): ReasonCode? =
		when {
			config.scheme == DrmScheme.PLAYREADY -> ReasonCode.SOURCE_PROTECTED
			config.hdcpRequired == HdcpLevel.TYPE_1 -> ReasonCode.SCREEN_HDCP_MISSING
			else -> null
		}

	private fun checkPlayback(vararg renditions: Pair<SourceVersion, DrmConfig>) =
		runTest {
			val versions = renditions.map { it.first }
			val streams = renditions.associate { (version, config) -> version.url to config }
			val film = Film(SourceOffer("screen", versions, emptyList()))
			val screen = Screen()
			val player = ComposedPlayer(backend = screen, video = screen, scope = backgroundScope)
			val errors = mutableListOf<PlayerErrorEvent>()
			val switches = mutableListOf<String>()
			player.on(CoreEvents.Error) { errors += it }
			player.on(SourceEvents.Switched) { switches += it.to }
			player.setup()
			player.queue(listOf(film))
			player.play()
			screen.tick(12.0)
			assertEquals(versions.first().url, screen.address)
			val rejected = mutableSetOf<String>()
			while (rejected.add(screen.address)) {
				val reason = refusal(streams.getValue(screen.address)) ?: break
				screen.fire(CanonicalBackendEvent.ERROR, EngineFailure(reason.id, 0, reason))
				testScheduler.runCurrent()
			}

			assertNull(refusal(streams.getValue(screen.address)), "the output still rejects the selected stream")
			assertEquals(versions.last().id, switches.lastOrNull())
			assertEquals(film.id, player.item()?.id)
			assertEquals(PlayState.PLAYING, player.state().playState)
			assertEquals(emptyList(), errors)
		}
}
