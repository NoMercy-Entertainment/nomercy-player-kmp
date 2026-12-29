// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.device.RequestableSource
import tv.nomercy.player.core.device.SourceAction
import tv.nomercy.player.core.device.SourceAnswer
import tv.nomercy.player.core.device.SourceContainer
import tv.nomercy.player.core.device.SourceOffer
import tv.nomercy.player.core.device.SourceRequester
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.core.ports.LiveSyncOptions
import tv.nomercy.player.testing.FakeVideoBackend
import tv.nomercy.player.video.item.VideoPlaylistItem
import tv.nomercy.player.video.item.WatchProgress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private data class Watched(
	override val id: String = "channel",
	override val url: String = "https://example.com/channel.m3u8",
	override val title: String? = null,
	override val durationSeconds: Double? = null,
	override val offer: SourceOffer? = null,
	override val progress: WatchProgress? = null,
) : VideoPlaylistItem

// The same answer for every engine: an engine only says whether its playlist is
// still open, and the player decides whether that is a live stream.
class LiveSignalTest {
	private val engine = FakeVideoBackend()
	private val heard: MutableList<Boolean> = mutableListOf()

	private fun engineSays(live: Boolean) {
		engine.live = live
		engine.fire(CanonicalBackendEvent.LIVE)
	}

	private suspend fun TestScope.playing(
		item: Watched,
		config: PlayerConfig = PlayerConfig(),
	): NMVideoPlayer {
		val player = NMVideoPlayer(backend = engine, video = engine, scope = backgroundScope)
		player.setup(config)
		player.on(VideoEvents.Live) { heard += it.live }
		player.load(item)
		return player
	}

	@Test
	fun aRecordedStreamIsNotLive() =
		runTest {
			val player = playing(Watched())

			engineSays(false)

			assertFalse(player.live())
			assertEquals(emptyList(), heard)
		}

	@Test
	fun anEngineThatReportsInfinityHasNoEndEvenWithoutAPlaylistFlag() =
		runTest {
			val stream =
				object : FakeVideoBackend() {
					override fun duration(): Double = Double.POSITIVE_INFINITY
				}
			val player = NMVideoPlayer(backend = stream, video = stream, scope = backgroundScope)
			player.setup()
			player.load(Watched())
			assertTrue(player.live())
			assertEquals(0.0, player.duration())
		}

	@Test
	fun anInfiniteLengthIsNotAKnownEnd() =
		runTest {
			val player = playing(Watched(durationSeconds = Double.POSITIVE_INFINITY))
			engineSays(true)
			assertTrue(player.live())
			assertEquals(listOf(true), heard)
		}

	@Test
	fun anOpenStreamIsLiveAndSaysSoOnce() =
		runTest {
			val player = playing(Watched())

			engineSays(true)
			engineSays(true)

			assertTrue(player.live())
			assertEquals(listOf(true), heard)
		}

	@Test
	fun theEngineIsToldHowToFollowALiveStreamBeforeTheFirstLoad() =
		runTest {
			playing(Watched())

			assertEquals(LiveSyncOptions(targetLatency = 6.0, maxCatchUpRate = 1.05, forwardBuffer = 12.0), engine.liveSyncGiven)
		}

	@Test
	fun theAppsOwnLiveSettingsReachTheEngine() =
		runTest {
			val chosen = LiveSyncOptions(targetLatency = 3.0, maxCatchUpRate = 1.0, forwardBuffer = 8.0)

			playing(Watched(), PlayerConfig(liveSync = chosen))

			assertEquals(chosen, engine.liveSyncGiven)
		}

	@Test
	fun aStreamThatEndsIsNotLiveAnyMore() =
		runTest {
			val player = playing(Watched())

			engineSays(true)
			engineSays(false)

			assertFalse(player.live())
			assertEquals(listOf(true, false), heard)
		}

	@Test
	fun anItemWithAKnownLengthIsNeverLive() =
		runTest {
			val player = playing(Watched(durationSeconds = 5_400.0))

			engineSays(true)

			assertFalse(player.live())
			assertEquals(emptyList(), heard)
		}

	@Test
	fun aSourceTheServerMakesIsNeverLive() =
		runTest {
			val target = RequestableSource("t:0", SourceContainer.HLS_FMP4, SourceAction.ENCODE, SourceAction.COPY)
			val requester =
				SourceRequester {
					SourceAnswer.Ready("https://example.com/made.m3u8", seek = {}, release = {})
				}
			val item = Watched(url = "", offer = SourceOffer("offer-1", emptyList(), listOf(target)))
			val player = playing(item, PlayerConfig(sourceRequester = requester))

			engineSays(true)

			assertFalse(player.live())
			assertEquals(emptyList(), heard)
		}

	@Test
	fun theNextItemStartsAsNotLive() =
		runTest {
			val player = playing(Watched())
			engineSays(true)

			player.load(Watched(id = "film", durationSeconds = 5_400.0))

			assertFalse(player.live())
			assertEquals(listOf(true, false), heard)
		}
}
