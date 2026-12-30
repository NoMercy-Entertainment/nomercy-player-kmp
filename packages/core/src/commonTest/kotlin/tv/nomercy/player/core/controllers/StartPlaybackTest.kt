// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.player.BufferState
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.core.ports.LoadOptions
import tv.nomercy.player.testing.FakeMediaBackend
import tv.nomercy.player.testing.TestItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class StartPlaybackTest {
	private val first = TestItem("first", "https://example.com/first.m3u8")
	private val second = TestItem("second", "https://example.com/second.m3u8")
	private val backend = FakeMediaBackend()

	private fun TestScope.queued(engine: FakeMediaBackend = backend): ComposedPlayer =
		ComposedPlayer(engine, scope = backgroundScope).apply { queue(listOf(first, second)) }

	// line-start/start-first-item-not-primed
	@Test
	fun setupShowsTheFirstQueuedFrameWithoutStartingSound() =
		runTest {
			val engine =
				object : FakeMediaBackend() {
					override val reportsRenderedFirstFrame: Boolean = true

					override suspend fun load(
						url: String,
						opts: LoadOptions,
					) {
						super.load(url, opts)
						fire(CanonicalBackendEvent.FIRST_FRAME_RENDERED)
					}
				}
			val player = queued(engine)
			val events = mutableListOf<String>()
			player.on(CoreEvents.FirstFrame) { events += "frame" }
			player.on(CoreEvents.Play) { events += "play" }

			player.setup()
			testScheduler.runCurrent()

			assertEquals(listOf(first.url), engine.loadedUrls)
			assertFalse(engine.loadedOptions.single().autoplay)
			assertEquals(listOf("frame"), events)
			assertFalse(player.playState() == PlayState.PLAYING)
		}

	// line-start/state-stall-read-as-pause
	@Test
	fun aStallKeepsTheDurationAndPlayIntent() =
		runTest {
			val player = queued()
			player.setup()
			player.play()
			backend.durationValue = 120.0
			backend.fire(CanonicalBackendEvent.DURATION_CHANGE)
			backend.fire(CanonicalBackendEvent.FIRST_FRAME_RENDERED)
			backend.currentTimeValue = 25.0
			backend.fire(CanonicalBackendEvent.TIME_UPDATE)

			backend.durationValue = 0.0
			backend.fire(CanonicalBackendEvent.WAITING)

			assertEquals(120.0, player.stateFlow.value.duration)
			assertEquals(BufferState.STALLED, player.stateFlow.value.bufferState)
			assertEquals(PlayState.PLAYING, player.playState())
		}

	// line-start/transport-phone-does-not-stay-paused
	@Test
	fun aPausedTitleStaysPausedWhenDataReturnsUntilPlayIsPressed() =
		runTest {
			val player = queued()
			player.setup()
			player.play()
			backend.fire(CanonicalBackendEvent.WAITING)
			player.pause()
			val changes = mutableListOf<PlayState>()
			player.on(CoreEvents.Play) { changes += player.playState() }

			backend.fire(CanonicalBackendEvent.CAN_PLAY)
			backend.fire(CanonicalBackendEvent.PLAYING)
			testScheduler.runCurrent()
			assertEquals(PlayState.PAUSED, player.playState())
			assertEquals(emptyList(), changes)

			player.play()
			assertEquals(listOf(PlayState.PLAYING), changes)
		}

	// line-start/transport-play-does-nothing-unknown
	@Test
	fun playAndSelectingAnotherLoadedTitleBothStartTheChosenTitle() =
		runTest {
			val player = queued()
			player.setup()
			val playing = mutableListOf<String>()
			player.on(CoreEvents.Playing) { playing += backend.loadedUrls.last() }

			player.item(first.id, false)
			player.play()
			player.pause()
			player.item(second.id, false)
			player.item(second.id, true)

			assertEquals(listOf(first.url, second.url), playing)
			assertEquals(PlayState.PLAYING, player.playState())
		}

	// system-setup/preroll-early
	@Test
	fun preparationStartsOnceAtTheConfiguredLeadTime() =
		runTest {
			val player = queued()
			val prepared = mutableListOf<String>()
			player.on(CoreEvents.PreloadStart) { prepared += it.item.id }
			player.setup(PlayerConfig(preloadLeadSeconds = 12.0))
			player.play()
			backend.durationValue = 120.0

			backend.currentTimeValue = 107.0
			backend.fire(CanonicalBackendEvent.TIME_UPDATE)
			testScheduler.runCurrent()
			assertEquals(emptyList(), prepared)

			backend.currentTimeValue = 108.0
			repeat(2) {
				backend.fire(CanonicalBackendEvent.TIME_UPDATE)
				testScheduler.runCurrent()
				assertEquals(listOf(second.id), prepared)
			}
		}
}
