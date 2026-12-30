// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.media.Chapter
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.player.RecoveryLimits
import tv.nomercy.player.core.ports.CrossfadeTransitionStrategy
import tv.nomercy.player.core.ports.DefaultPreloadStrategy
import tv.nomercy.player.core.ports.FetchResponse
import tv.nomercy.player.core.ports.LoadOptions
import tv.nomercy.player.core.ports.PreloadContext
import tv.nomercy.player.core.ports.RecoveryLimited
import tv.nomercy.player.testing.FakeMediaBackend
import tv.nomercy.player.testing.FakeStorage
import tv.nomercy.player.testing.TestItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SetupPlaybackTest {
	private class StandbyBackend :
		FakeMediaBackend(),
		RecoveryLimited {
		var standby: String? = null
		var limits: (() -> RecoveryLimits)? = null

		override fun useRecoveryLimits(limits: () -> RecoveryLimits) {
			this.limits = limits
		}

		override fun prerollSource(
			url: String,
			opts: LoadOptions,
		) {
			standby = url
		}
	}

	private val backend = StandbyBackend()
	private val player = ComposedPlayer(backend = backend, storage = FakeStorage())
	private val opening = TestItem("opening")

	@Test
	fun theBackendReadsTheConfiguredRecoveryWindow() =
		runTest {
			assertEquals(140, PlayerConfig().recoveryLimits.noLineSeconds)
			val limits = RecoveryLimits().apply { noLineSeconds = 12 }
			player.setup(PlayerConfig(recoveryLimits = limits))
			assertEquals(12, backend.limits?.invoke()?.noLineSeconds)
			player.dispose()
		}

	@Test
	fun aPlaylistAddressUsesTheConfiguredFetchAndParserBeforeOpening() =
		runTest {
			val address = "https://example.com/queue.json"
			val body = """[{"id":"opening","url":"${opening.url}"}]"""
			val config =
				PlayerConfig(
					playlist = address,
					autoPlay = true,
					fetch = { url, _ ->
						assertEquals(address, url)
						FetchResponse(200, body = body)
					},
				)
			player.setup(config)
			assertEquals(listOf(opening.url), backend.loadedUrls)
			assertEquals(1, backend.playCount)
			player.dispose()
		}

	@Test
	fun startAtUsesSecondsAndZeroOverridesSavedProgress() =
		runTest {
			assertEquals(null, LoadOptions().startAt)
			player.context.startPositionFor = { 8_000L }
			player.load(opening)
			player.load(opening, LoadOptions(startAt = 1.25))
			player.load(opening, LoadOptions(startAt = 0.0))
			assertEquals(listOf(8_000L, 1_250L, 0L), backend.loadedOptions.map { it.startPositionMs })
			player.dispose()
		}

	@Test
	fun nextSlotPreparesWithoutReplacingPlayback() =
		runTest {
			assertEquals("current", LoadOptions().slot)
			player.load(opening)
			val next = TestItem("credits")
			player.load(next, LoadOptions(slot = "next"))
			assertEquals(listOf(opening.url), backend.loadedUrls)
			assertEquals(next.url, backend.standby)
			player.dispose()
		}

	@Test
	fun fadeInRampsTheEngineAndLeavesUserVolumeAlone() =
		runTest {
			assertEquals(0.0, LoadOptions().fadeIn)
			launch { player.load(opening, LoadOptions(fadeIn = 1.0)) }
			delay(501)
			assertEquals(0.5f, backend.volume())
			assertEquals(100, player.volume())
			player.load(TestItem("credits"))
			assertEquals(1f, backend.volume())
			player.volume(40)
			val chosen = backend.volume()
			delay(501)
			assertEquals(chosen, backend.volume())
			player.dispose()
		}

	@Test
	fun volumeNudgesUseSetupUnlessTheCallerGivesAStep() =
		runTest {
			assertEquals(5, PlayerConfig().volumeStep)
			player.setup(PlayerConfig(volumeStep = 7))
			player.volumeDown()
			assertEquals(93, player.volume())
			player.volumeDown(2)
			player.volumeUp()
			assertEquals(98, player.volume())
			player.volume.volumeDown()
			assertEquals(91, player.volume())
			player.volume.volumeUp()
			assertEquals(98, player.volume())
			player.dispose()
		}

	@Test
	fun previousUsesTheConfiguredRestartWindowIncludingItsBoundary() =
		runTest {
			assertEquals(3.0, PlayerConfig().chapterRestartSeconds)
			player.setup(PlayerConfig(chapterRestartSeconds = 6.0))
			player.queue(listOf(opening))
			player.chapters(listOf(Chapter(startTime = 0.0, title = "Intro"), Chapter(startTime = 60.0, title = "Act")))
			player.time(66.0)
			player.previousChapter()
			assertEquals(0.0, player.time())
			player.dispose()
		}

	@Test
	fun startupMuteRestoresTheConfiguredVolume() =
		runTest {
			assertFalse(PlayerConfig().muted)
			player.setup(PlayerConfig(defaultVolume = 42, muted = true))
			assertEquals(0, player.volume())
			assertEquals(1, backend.muteCount)
			player.unmute()
			assertEquals(42, player.volume())
			player.dispose()
		}

	@Test
	fun speedMenuUsesTheSuppliedRates() =
		runTest {
			assertEquals(listOf(0.25, 0.5, 0.75, 1.0, 1.25, 1.5, 1.75, 2.0), PlayerConfig().playbackRates)
			val rates = listOf(1.0, 1.2)
			player.setup(PlayerConfig(playbackRates = rates))
			assertEquals(rates, player.playbackRates())
			player.dispose()
		}

	@Test
	fun setupLeavesTheQueueAndEngineIdleByDefault() =
		runTest {
			player.setup()
			assertTrue(player.queue().isEmpty())
			assertEquals(0, backend.playCount)
			player.dispose()
		}

	@Test
	fun autoplayStartsTheTransformedOpeningItemAndLaterInsertsUseTheSameTransform() =
		runTest {
			val config =
				PlayerConfig(
					playlist = listOf(opening),
					autoPlay = true,
					transformPlaylistItem = { item -> TestItem(item.id, "https://example.com/${item.id}") },
				)
			player.setup(config)
			assertEquals(listOf("https://example.com/opening"), backend.loadedUrls)
			assertEquals(1, backend.playCount)
			player.queueAppend(listOf(TestItem("credits")))
			assertEquals("https://example.com/credits", player.queue().last().url)
			player.dispose()
		}

	@Test
	fun setupStrategiesControlWhenTheNextItemIsPreparedAndMixed() =
		runTest {
			val nearEnd = PreloadContext(currentTime = 95.0, duration = 100.0, nextItem = opening)
			assertTrue(player.preloadStrategy().shouldPreload(nearEnd))
			assertFalse(player.transitionStrategy().shouldTransition(nearEnd))
			player.setup(
				PlayerConfig(
					preloadStrategy = DefaultPreloadStrategy(1.0),
					transitionStrategy = CrossfadeTransitionStrategy(leadSeconds = 6.0),
				),
			)
			assertFalse(player.preloadStrategy().shouldPreload(nearEnd))
			assertTrue(player.transitionStrategy().shouldTransition(nearEnd))
			player.dispose()
		}
}
