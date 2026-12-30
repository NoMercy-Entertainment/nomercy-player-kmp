// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.device.DeviceHost
import tv.nomercy.player.core.device.SourceChosen
import tv.nomercy.player.core.device.SourceContainer
import tv.nomercy.player.core.device.SourceEvents
import tv.nomercy.player.core.device.SourceOffer
import tv.nomercy.player.core.device.SourceRefused
import tv.nomercy.player.core.device.SourceSwitched
import tv.nomercy.player.core.device.SourceVersion
import tv.nomercy.player.core.device.VideoCodec
import tv.nomercy.player.core.device.VideoFacts
import tv.nomercy.player.core.device.VideoRange
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.media.PlaylistItem
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.ports.LoadOptions
import tv.nomercy.player.core.ports.QualityLevel
import tv.nomercy.player.testing.FakeVideoBackend
import kotlin.test.Test
import kotlin.test.assertEquals

internal data class ChangedItem(
	override val id: String,
	override val offer: SourceOffer?,
	override val url: String = "",
	override val title: String? = null,
) : PlaylistItem

internal class HostedEngine(
	private val host: DeviceHost,
) : FakeVideoBackend() {
	val loads: MutableList<Pair<String, LoadOptions>> = mutableListOf()
	override val deviceHost: DeviceHost get() = host

	override suspend fun load(
		url: String,
		opts: LoadOptions,
	) {
		loads += url to opts
		super.load(url, opts)
	}
}

private fun version(
	id: String,
	codec: VideoCodec,
) = SourceVersion(
	id,
	"https://example.com/${codec.id}-${id.last()}.mp4",
	SourceContainer.MP4,
	video = VideoFacts(codec, 1920, 1080, frameRate = 24.0, bitDepth = 8, range = VideoRange.SDR),
)

/** A player whose device changes while an offered item plays. */
class DeviceChangeTest {
	private val host = ChangingDeviceHost()
	private val engine = HostedEngine(host)
	private val chosen: MutableList<SourceChosen> = mutableListOf()
	private val refused: MutableList<SourceRefused> = mutableListOf()
	private val switched: MutableList<SourceSwitched> = mutableListOf()
	private val errors: MutableList<String> = mutableListOf()

	private val rough = version("v:0", VideoCodec.H264)
	private val smooth = version("v:1", VideoCodec.H265)
	private val offered = ChangedItem("offered", SourceOffer("offer-1", listOf(rough, smooth), emptyList()))
	private val twins =
		ChangedItem(
			"twins",
			SourceOffer("offer-2", listOf(version("v:2", VideoCodec.H265), version("v:3", VideoCodec.H265)), emptyList()),
		)

	private suspend fun TestScope.player(item: ChangedItem = offered): ComposedPlayer {
		val player =
			ComposedPlayer(backend = engine, video = engine, scope = backgroundScope, storage = InMemoryStorage())
		player.on(SourceEvents.Chosen) { chosen += it }
		player.on(SourceEvents.Refused) { refused += it }
		player.on(SourceEvents.Switched) { switched += it }
		player.on(CoreEvents.Error) { errors += it.code }
		player.on(CoreEvents.ItemFailed) { errors += it.error.code }
		player.setup(PlayerConfig())
		player.load(item, LoadOptions(autoplay = true))
		runCurrent()
		return player
	}

	/** The device says something changed, and is quiet long enough after it. */
	private fun TestScope.change() {
		host.change()
		advanceTimeBy(1_001)
		runCurrent()
	}

	private fun urls(): List<String> = engine.loads.map { it.first }

	@Test
	fun aVersionThatBecomesNoIsLeftAtTheSameSecondWithoutAnError() =
		runTest {
			player()
			engine.tick(42.0)
			host.blocked = true
			change()

			assertEquals(listOf(smooth.url, rough.url), urls())
			assertEquals(
				42_000,
				engine.loads
					.last()
					.second.startPositionMs,
			)
			assertEquals(listOf("v:1" to 42.0), refused.map { it.id to it.atSeconds })
			assertEquals(listOf("v:1" to "v:0"), switched.map { it.from to it.to })
			assertEquals(emptyList(), errors)
		}

	@Test
	fun changesThatComeTogetherCountAsOne() =
		runTest {
			player()
			host.blocked = true
			val before = host.asked
			repeat(3) {
				host.change()
				advanceTimeBy(600)
				runCurrent()
			}
			assertEquals(before, host.asked)

			advanceTimeBy(1_000)
			runCurrent()
			assertEquals(listOf(smooth.url, rough.url), urls())
		}

	@Test
	fun aNoIsNotRememberedAndTheBetterVersionComesBack() =
		runTest {
			host.blocked = true
			player()
			engine.tick(10.0)
			host.blocked = false
			change()

			assertEquals(listOf(rough.url, smooth.url), urls())
			assertEquals(
				10_000,
				engine.loads
					.last()
					.second.startPositionMs,
			)
			// The move back is a change the viewer did not pick: told as switched, never as chosen.
			assertEquals(listOf("v:0"), chosen.map { it.id })
			assertEquals(listOf("v:0" to "v:1"), switched.map { it.from to it.to })
			// Only the "no" told when it opened: it has no second, and the move back adds nothing.
			assertEquals(listOf("v:1" to null), refused.map { it.id to it.atSeconds })
		}

	@Test
	fun theSameGroupIsNoReasonToMove() =
		runTest {
			player(twins)
			change()

			assertEquals(1, engine.loads.size)
		}

	@Test
	fun aPickedQualityHoldsBackABetterVersion() =
		runTest {
			host.blocked = true
			val player = player()
			player.quality(QualityLevel(height = 1080, bitrate = 5_000_000, codec = "avc1", width = 1920, label = "1080p"))
			host.blocked = false
			change()

			assertEquals(listOf(rough.url), urls())
		}

	@Test
	fun onlyOneMoveEveryThirtySecondsButANoDoesNotWait() =
		runTest {
			player()
			host.blocked = true
			change()
			host.blocked = false
			change()
			assertEquals(listOf(smooth.url, rough.url), urls())

			advanceTimeBy(30_000)
			runCurrent()
			assertEquals(listOf(smooth.url, rough.url, smooth.url), urls())

			host.blocked = true
			change()
			assertEquals(listOf(smooth.url, rough.url, smooth.url, rough.url), urls())
		}

	@Test
	fun pausedStaysPausedAndTheSpeedStays() =
		runTest {
			val player = player()
			player.playbackRate(1.5)
			player.pause()
			host.blocked = true
			change()

			assertEquals(
				false,
				engine.loads
					.last()
					.second.autoplay,
			)
			assertEquals(1.5, engine.playbackRate())
		}

	@Test
	fun anItemWithoutAnOfferDoesNotMove() =
		runTest {
			player(ChangedItem("plain", offer = null, url = "https://example.com/plain.mp4"))
			host.blocked = true
			change()

			assertEquals(listOf("https://example.com/plain.mp4"), urls())
		}

	@Test
	fun aStoppedPlayerDoesNotMove() =
		runTest {
			val player = player()
			player.transport.stop()
			host.blocked = true
			change()

			assertEquals(1, engine.loads.size)
		}

	@Test
	fun aNewEngineIsListenedToAndAReleasedPlayerStops() =
		runTest {
			val player = player()
			assertEquals(1, host.heard.subscriptionCount.value)
			val next = ChangingDeviceHost()
			player.bridge.attach(HostedEngine(next))
			runCurrent()
			assertEquals(listOf(0, 1), listOf(host.heard.subscriptionCount.value, next.heard.subscriptionCount.value))

			player.dispose()
			runCurrent()
			assertEquals(0, next.heard.subscriptionCount.value)
		}
}
