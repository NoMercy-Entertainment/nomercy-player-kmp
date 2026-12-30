// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.drm

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.controllers.ComposedPlayer
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.core.ports.FetchOptions
import tv.nomercy.player.core.ports.FetchResponse
import tv.nomercy.player.core.ports.Fetcher
import tv.nomercy.player.testing.FakeMediaBackend
import tv.nomercy.player.testing.TestItem
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class RestLicenseTest {
	private val backend = FakeMediaBackend()
	private val challenge = byteArrayOf(1, 2, 3)
	private val license = byteArrayOf(4, 5, 6)
	private val engine =
		object : DrmCapability {
			override fun supports(scheme: DrmScheme): Boolean = scheme == DrmScheme.WIDEVINE
		}

	private suspend fun TestScope.player(fetcher: Fetcher): ComposedPlayer =
		ComposedPlayer(backend, scope = backgroundScope, fetcher = fetcher).also { it.setup() }

	private fun protection(headers: Map<String, String>): DrmPlugin {
		val config =
			DrmConfig(
				DrmScheme.WIDEVINE,
				licenseUrl = "https://example.com/license",
				signRequest = { exchange -> DrmLicenseExchange(exchange.body, headers) },
			)
		return DrmPlugin(config, engine)
	}

	// protection/headers
	@Test
	fun theLicenseRequestCarriesTheCurrentSourcesSignedHeaders() =
		runTest {
			val requests = mutableListOf<FetchOptions>()
			val player =
				player { _, options ->
					requests += options
					FetchResponse(status = 200, bytes = license)
				}
			val sources = listOf(mapOf("X-Title" to "first", "X-Edition" to "short"), mapOf("X-Title" to "second"))
			for (headers in sources) {
				val plugin = protection(headers)
				player.addPlugin(plugin)
				assertContentEquals(license, plugin.fetchLicense(challenge))
				player.removePlugin(plugin)
			}
			assertEquals(sources, requests.map { options -> options.headers.filterKeys { it in sources.first() } })
		}

	// protection/key-pending
	@OptIn(ExperimentalCoroutinesApi::class)
	@Test
	fun waitingForAnOutstandingLicenseDoesNotFailPlayback() =
		runTest {
			val reply = CompletableDeferred<FetchResponse>()
			val posted = mutableListOf<FetchOptions>()
			val player =
				player { _, options ->
					posted += options
					reply.await()
				}
			val failures = mutableListOf<String>()
			player.on(CoreEvents.Error) { failures += it.code }
			player.on(CoreEvents.Fatal) { failures += it.code }
			player.on(CoreEvents.ItemFailed) { failures += it.error.code }
			val plugin = protection(emptyMap())
			player.addPlugin(plugin)
			player.queue(listOf(TestItem("film")))
			player.play()
			val exchange = backgroundScope.async { plugin.fetchLicense(challenge) }
			testScheduler.runCurrent()
			assertContentEquals(challenge, posted.single().bodyBytes)
			backend.fire(CanonicalBackendEvent.WAITING)
			testScheduler.advanceTimeBy(2_000L)
			assertFalse(exchange.isCompleted)

			reply.complete(FetchResponse(status = 200, bytes = license))
			assertContentEquals(license, exchange.await())
			backend.fire(CanonicalBackendEvent.PLAYING)
			testScheduler.runCurrent()
			assertEquals(emptyList(), failures)
			assertEquals(PlayState.PLAYING, player.state().playState)
		}
}
