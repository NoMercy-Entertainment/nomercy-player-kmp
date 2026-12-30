// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package tv.nomercy.player.core.drm

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.controllers.ComposedPlayer
import tv.nomercy.player.core.errors.PlayerError
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.core.ports.FetchResponse
import tv.nomercy.player.core.ports.Fetcher
import tv.nomercy.player.testing.FakeMediaBackend
import tv.nomercy.player.testing.TestItem
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class KnownLicenseExchangeTest {
	private val item = TestItem("film", url = "https://example.com/film.mpd")
	private val challenge = byteArrayOf(1, 2)
	private val license = byteArrayOf(3, 4)
	private val otherChallenge = byteArrayOf(5, 6)
	private val otherLicense = byteArrayOf(7, 8)

	private suspend fun TestScope.protectedPlayer(
		stream: TestItem = item,
		fetcher: Fetcher,
	): Pair<ComposedPlayer, DrmPlugin> {
		val player = ComposedPlayer(backend = FakeMediaBackend(), scope = backgroundScope, fetcher = fetcher)
		val config = DrmConfig(DrmScheme.WIDEVINE, licenseUrl = "https://example.com/license")
		val engine =
			object : DrmCapability {
				override fun supports(scheme: DrmScheme): Boolean = scheme == config.scheme
			}
		val plugin = DrmPlugin(config, engine)
		player.setup()
		player.addPlugin(plugin)
		player.queue(listOf(stream))
		player.play()
		return player to plugin
	}

	// protection/retry
	@Test
	fun aTemporaryLicenseFailureRetriesTheChallengeForTheSameFilm() =
		runTest {
			val requests = mutableListOf<List<Byte>>()
			val (player, plugin) =
				protectedPlayer { _, options ->
					requests += requireNotNull(options.bodyBytes).toList()
					if (requests.size == 1) FetchResponse(503) else FetchResponse(200, bytes = license)
				}

			assertContentEquals(license, plugin.fetchLicense(challenge))
			assertEquals(listOf(challenge.toList(), challenge.toList()), requests)
			assertEquals(item.id, player.item()?.id)
		}

	// protection/stop-retries
	@Test
	fun stoppingTheFilmCancelsItsScheduledLicenseRetry() =
		runTest {
			val requests = mutableListOf<String>()
			val (player, plugin) =
				protectedPlayer { url, _ ->
					requests += url
					if (requests.size == 1) FetchResponse(503) else FetchResponse(200, bytes = license)
				}
			val pending = async { plugin.fetchLicense(challenge) }
			runCurrent()
			assertTrue(pending.isActive)
			assertEquals(1, requests.size)

			player.stop()
			pending.join()
			assertEquals(1, requests.size)
		}

	// protection/stale
	@Test
	fun aLateLicenseAfterStopLeavesTheNextFilmPlaying() =
		runTest {
			replaceDuringRequest(FetchResponse(200, bytes = license))
		}

	// protection/old-keys
	@Test
	fun aRefusalForThePreviousFilmCannotStopTheNextOne() =
		runTest {
			replaceDuringRequest(FetchResponse(403))
		}

	private suspend fun TestScope.replaceDuringRequest(response: FetchResponse) {
		val reply = CompletableDeferred<FetchResponse>()
		val (player, plugin) =
			protectedPlayer { _, options ->
				if (otherChallenge.contentEquals(options.bodyBytes)) FetchResponse(200, bytes = otherLicense) else reply.await()
			}
		val errors = mutableListOf<String>()
		player.on(CoreEvents.Error) { errors += it.code }
		player.on(CoreEvents.Fatal) { errors += it.code }
		player.on(DrmEvents.KeyErrorOnPlayer) { errors += it.code }
		val request =
			async {
				try {
					plugin.fetchLicense(challenge)
				} catch (failure: PlayerError) {
					assertEquals(403, response.status, failure.message)
				}
			}
		runCurrent()
		assertTrue(request.isActive)
		player.stop()
		val next = TestItem("next", url = "https://example.com/next.mpd")
		player.queue(listOf(next))
		player.play()
		runCurrent()
		assertEquals(PlayState.PLAYING, player.playState())

		reply.complete(response)
		request.join()
		runCurrent()
		assertContentEquals(otherLicense, plugin.fetchLicense(otherChallenge))
		assertEquals(emptyList(), errors)
		assertEquals(next.id, player.item()?.id)
		assertEquals(PlayState.PLAYING, player.playState())
	}

	// protection/session-race
	@Test
	fun concurrentChallengesReceiveTheirOwnLicensesInReverseReplyOrder() =
		runTest {
			val firstReply = CompletableDeferred<ByteArray>()
			val fetcher =
				Fetcher { _, options ->
					val bytes =
						when {
							challenge.contentEquals(options.bodyBytes) -> firstReply.await()
							otherChallenge.contentEquals(options.bodyBytes) -> otherLicense
							else -> error("unknown challenge")
						}
					FetchResponse(200, bytes = bytes)
				}
			val (_, plugin) = protectedPlayer(fetcher = fetcher)
			val other = TestItem("other", url = "https://example.com/other.mpd")
			val (_, otherPlugin) = protectedPlayer(other, fetcher)
			val first = async { plugin.fetchLicense(challenge) }
			runCurrent()
			assertTrue(first.isActive)
			val second = async { otherPlugin.fetchLicense(otherChallenge) }
			runCurrent()
			val secondAnsweredFirst = second.isCompleted
			firstReply.complete(license)

			assertTrue(secondAnsweredFirst)
			assertContentEquals(otherLicense, second.await())
			assertContentEquals(license, first.await())
		}
}
