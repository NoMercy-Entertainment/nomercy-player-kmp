// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.net

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.controllers.ComposedPlayer
import tv.nomercy.player.core.drm.DrmConfig
import tv.nomercy.player.core.drm.DrmPlugin
import tv.nomercy.player.core.drm.DrmScheme
import tv.nomercy.player.core.ports.FetchResponse
import tv.nomercy.player.core.ports.Fetcher
import tv.nomercy.player.core.ports.RetryConfig
import tv.nomercy.player.testing.FakeMediaBackend
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class KnownRequestCancellationTest {
	// errors/cancel-retry
	@Test
	fun cancelingDuringBackoffPreventsAnotherRequest() =
		runTest {
			val requests = mutableListOf<String>()
			val signals = mutableListOf<FetchSignal>()
			val fetcher =
				Fetcher { url, _ ->
					requests += url
					FetchResponse(status = 503)
				}
			val pipeline = AuthFetch(fetcher = fetcher, onSignal = { signals += it })
			val segment = "https://example.com/film/part.ts"
			val request = launch { pipeline.fetch(segment, retry = RetryConfig(attempts = 2, baseMs = 1_000)) }
			testScheduler.advanceTimeBy(500)
			assertEquals(1, signals.count { it is FetchSignal.Retry })
			assertTrue(request.isActive)
			request.cancelAndJoin()
			testScheduler.advanceTimeBy(2_000)
			assertEquals(listOf(segment), requests)
		}

	// errors/license-abort
	@Test
	fun aCanceledLicenseExchangeReturnsCancellationToTheCaller() =
		runTest {
			val canceled = CancellationException("License request withdrawn")
			val requests = mutableListOf<String>()
			val fetcher =
				Fetcher { url, options ->
					requests += "${options.method} $url"
					throw canceled
				}
			val player = ComposedPlayer(FakeMediaBackend(), scope = backgroundScope, fetcher = fetcher)
			val endpoint = "https://example.com/license"
			val plugin = DrmPlugin(DrmConfig(DrmScheme.CLEAR, licenseUrl = endpoint))
			player.setup()
			player.addPlugin(plugin)

			val failure = assertFailsWith<CancellationException> { plugin.fetchLicense(byteArrayOf(1, 2)) }
			assertEquals(canceled.message, failure.message)
			assertEquals(listOf("POST $endpoint"), requests)
		}
}
