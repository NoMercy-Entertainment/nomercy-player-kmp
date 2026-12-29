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
import tv.nomercy.player.core.device.ReasonCode
import tv.nomercy.player.core.errors.CoreErrorCodes
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.PlayerErrorEvent
import tv.nomercy.player.core.events.StreamError
import tv.nomercy.player.core.media.PlaylistItem
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.core.ports.DefaultPreloadStrategy
import tv.nomercy.player.core.ports.EngineFailure
import tv.nomercy.player.core.ports.FetchResponse
import tv.nomercy.player.core.ports.PreloadAsset
import tv.nomercy.player.core.ports.PreloadStrategy
import tv.nomercy.player.testing.FakeMediaBackend
import tv.nomercy.player.testing.TestItem
import kotlin.test.Test
import kotlin.test.assertEquals

/** A stream that fails and a preload that fails both say why. */
class WhyStreamFailsTest {
	private val backend = FakeMediaBackend()
	private val heard: MutableList<StreamError> = mutableListOf()

	private suspend fun TestScope.playing() {
		val player = ComposedPlayer(backend = backend, scope = backgroundScope)
		player.on(CoreEvents.StreamError) { heard += it }
		player.queue(listOf(TestItem("a")))
		player.setup()
		player.play()
		backend.fire(CanonicalBackendEvent.CAN_PLAY)
		runCurrent()
	}

	@Test
	fun aStreamFailureCarriesTheReasonOfTheEngine() =
		runTest {
			playing()
			backend.fire(CanonicalBackendEvent.STREAM_ERROR, EngineFailure("HTTP 503", 503, ReasonCode.SERVER_ERROR))

			assertEquals(ReasonCode.SERVER_ERROR, heard.single().reason)
		}

	@Test
	fun aStreamFailureWithOnlyAWordSaysUnexplained() =
		runTest {
			playing()
			backend.fire(CanonicalBackendEvent.STREAM_ERROR, "connection reset")

			assertEquals(ReasonCode.UNEXPLAINED_ERROR, heard.single().reason)
		}

	@Test
	fun aStreamThatIsTriedAgainSaysWhy() =
		runTest {
			playing()
			val failure = EngineFailure("ERROR_CODE_IO_NETWORK_CONNECTION_FAILED", 0, ReasonCode.NETWORK_UNREACHABLE)
			backend.fire(CanonicalBackendEvent.ERROR, failure)
			advanceTimeBy(1)
			runCurrent()

			assertEquals(false to ReasonCode.NETWORK_UNREACHABLE, heard.single().fatal to heard.single().reason)
		}

	@Test
	fun aPreloadTheServerRefusedIsToldWithItsReason() =
		runTest {
			val warnings: MutableList<PlayerErrorEvent> = mutableListOf()
			val player =
				ComposedPlayer(
					backend = backend,
					scope = backgroundScope,
					fetcher = { _, _ -> FetchResponse(status = 503) },
				)
			player.on(CoreEvents.Warning) { warnings += it }
			player.setPreloadStrategy(
				object : PreloadStrategy by DefaultPreloadStrategy() {
					override fun assetsToPreload(item: PlaylistItem): List<PreloadAsset> =
						listOf(PreloadAsset(url = "https://films.test/next.mp4", category = "media"))
				},
			)

			player.preloadNow(TestItem("next"))

			val told: PlayerErrorEvent = warnings.single { it.code == CoreErrorCodes.PRELOAD_FAILED }
			assertEquals(ReasonCode.SERVER_ERROR, told.reason)
		}
}
