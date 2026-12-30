// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.core.ports.LiveStreamBackend
import tv.nomercy.player.core.ports.LoadOptions
import tv.nomercy.player.testing.FakeMediaBackend
import tv.nomercy.player.testing.TestItem
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class KnownSeekTest {
	private val item = TestItem(id = "first", url = "https://example.com/first.m3u8")

	private suspend fun TestScope.open(engine: FakeMediaBackend): ComposedPlayer {
		val player = ComposedPlayer(engine, scope = backgroundScope)
		player.setup()
		player.load(item)
		return player
	}

	// seek/fraction
	@Test
	fun halfASecondSurvivesTheTripToTheEngineAndBack() =
		runTest {
			val engine = FakeMediaBackend().apply { durationValue = 60.0 }
			val player = open(engine)
			val positions = mutableListOf<Double>()
			player.on(CoreEvents.Seeked) { positions += it.time }

			player.time(0.5)

			assertEquals(0.5, engine.currentTime())
			assertEquals(listOf(0.5), positions)
			assertEquals(0.5, player.time())
		}

	// seek/forward-limit
	@Test
	fun forwardStopsAtTheEndWhenLessThanOneStepRemains() =
		runTest {
			val engine = FakeMediaBackend().apply { durationValue = 60.0 }
			val player = open(engine)
			player.time(58.0)
			player.forward()

			assertEquals(listOf(58.0, 60.0), engine.seekedTo)
			assertEquals(60.0, player.time())
		}

	// seek/live-recovery
	@Test
	fun aLiveReloadDoesNotRestoreAnOffsetFromTheOldWindow() =
		runTest {
			val engine =
				object : FakeMediaBackend(), LiveStreamBackend {
					override fun isLive() = true
				}
			val player = open(engine)
			player.play()
			engine.currentTimeValue = 42.0
			engine.fire(CanonicalBackendEvent.TIME_UPDATE)
			engine.fire(CanonicalBackendEvent.ERROR, "ERROR_CODE_IO_NETWORK_CONNECTION_FAILED")
			advanceTimeBy(StreamRecovery.FIRST_RETRY_DELAY_MS + 1)

			assertEquals(listOf(item.url, item.url), engine.loadedUrls)
			assertEquals(0L, engine.loadedOptions.last().startPositionMs)
		}

	// seek/latest-before-ready
	@Test
	fun onlyTheLastEarlyTargetTakesEffectWhenMetadataArrives() =
		runTest {
			val engine = OpeningEngine()
			val player = open(engine)
			player.time(20.0)
			player.time(45.0)
			player.time(12.0)
			engine.ready()

			assertEquals(listOf(12.0), engine.seekedTo)
			assertEquals(12.0, player.time())
		}

	// seek/replaced-source
	@Test
	fun replacingTheSourceDropsItsUnsettledSeek() =
		runTest {
			val engine = OpeningEngine()
			val player = open(engine)
			player.time(45.0)
			assertEquals(45.0, player.time())

			player.load(TestItem(id = "second", url = "https://example.com/second.m3u8"))
			engine.ready()

			assertEquals(2, engine.loadedUrls.size)
			assertEquals(0L, engine.loadedOptions.last().startPositionMs)
			assertEquals(emptyList(), engine.seekedTo)
			assertEquals(0.0, player.time())
		}
}

// A demuxer that cannot apply a seek until it has opened the stream.
private class OpeningEngine : FakeMediaBackend() {
	override suspend fun load(
		url: String,
		opts: LoadOptions,
	) {
		loadedUrls += url
		loadedOptions += opts
		fire(CanonicalBackendEvent.LOAD_START)
	}

	override fun currentTime(seconds: Double) {
		if (durationValue > 0.0) super.currentTime(seconds)
	}

	fun ready() {
		durationValue = 60.0
		fire(CanonicalBackendEvent.LOADED_METADATA)
		fire(CanonicalBackendEvent.CAN_PLAY)
	}
}
