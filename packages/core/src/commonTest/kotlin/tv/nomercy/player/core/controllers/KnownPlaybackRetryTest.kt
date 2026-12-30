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
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.errors.CoreErrorCodes
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.core.ports.EngineFailure
import tv.nomercy.player.core.ports.LoadOptions
import tv.nomercy.player.testing.FakeMediaBackend
import tv.nomercy.player.testing.TestItem
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class KnownPlaybackRetryTest {
	private val first = TestItem("first", "https://example.com/first.m3u8")
	private val second = TestItem("second", "https://example.com/second.m3u8")
	private val backend =
		object : FakeMediaBackend() {
			var missing: String? = null

			override suspend fun load(
				url: String,
				opts: LoadOptions,
			) {
				if (url != missing) return super.load(url, opts)
				loadedUrls += url
				fire(CanonicalBackendEvent.ERROR, EngineFailure(CoreErrorCodes.MEDIA_ABSENT, 404))
			}
		}
	private val failures = mutableListOf<String>()
	private val errors = mutableListOf<String>()
	private val retries = mutableListOf<Boolean>()

	private suspend fun TestScope.playing(): ComposedPlayer {
		val player = ComposedPlayer(backend, scope = backgroundScope)
		player.on(CoreEvents.ItemFailed) { failures += it.item.id }
		player.on(CoreEvents.Error) { errors += it.code }
		player.on(CoreEvents.StreamError) { retries += it.fatal }
		player.queue(listOf(first, second))
		player.setup()
		player.play()
		backend.durationValue = 120.0
		backend.currentTimeValue = 12.0
		backend.fire(CanonicalBackendEvent.TIME_UPDATE)
		return player
	}

	private fun dropConnection() {
		backend.fire(CanonicalBackendEvent.ERROR, "ERROR_CODE_IO_NETWORK_CONNECTION_FAILED")
	}

	private fun fail() {
		val failure = EngineFailure("media/decode-fatal-all", 0).apply { isFinal = true }
		backend.fire(CanonicalBackendEvent.ERROR, failure)
	}

	// errors/seek-retry
	@Test
	fun aSeekDuringTheRetryDelayChoosesWhereTheFilmReopens() =
		runTest {
			val player = playing()
			dropConnection()
			testScheduler.runCurrent()
			player.time(37.0)
			testScheduler.advanceTimeBy(StreamRecovery.FIRST_RETRY_DELAY_MS + 1)

			assertEquals(listOf(first.url, first.url), backend.loadedUrls)
			assertEquals(37_000L, backend.loadedOptions.last().startPositionMs)
		}

	// line/retry-superseded, errors/stay-quiet
	@Test
	fun replacingTheSourceOfTheSameItemDropsItsRetryAndItsError() =
		runTest {
			val player = playing()
			dropConnection()
			testScheduler.runCurrent()
			val replacement = first.copy(url = second.url)
			assertEquals(listOf(false), retries)
			player.load(replacement)
			player.play()
			testScheduler.advanceTimeBy(StreamRecovery.FIRST_RETRY_DELAY_MS * 2)

			assertEquals(listOf(first.url, replacement.url), backend.loadedUrls)
			assertEquals(emptyList(), errors)
			assertEquals(emptyList(), failures)
			assertEquals(PlayState.PLAYING, player.playState())
		}

	// errors/obsolete-error
	@Test
	fun aReloadBeforeErrorDeliveryKeepsTheOldFailureOffTheNewFilm() =
		runTest {
			val player = playing()
			backend.missing = second.url
			player.next()
			assertEquals(listOf(first.url, second.url), backend.loadedUrls)
			assertEquals(emptyList(), failures)
			player.load(first)
			player.play()
			testScheduler.runCurrent()

			assertEquals(emptyList(), errors)
			assertEquals(emptyList(), failures)
			assertEquals(first.url, backend.loadedUrls.last())
			assertEquals(PlayState.PLAYING, player.playState())
		}

	// errors/repeated-failure
	@Test
	fun twoFailuresLeaveBothFilmsAvailableForAnotherAttempt() =
		runTest {
			val player = playing()
			repeat(2) {
				fail()
				testScheduler.runCurrent()
				player.play()
			}

			assertEquals(listOf(first.id, first.id), failures)
			assertEquals(listOf(first, second), player.queue())
			assertEquals(listOf(first.url, first.url, first.url), backend.loadedUrls)
			assertEquals(PlayState.PLAYING, player.playState())
		}
}
