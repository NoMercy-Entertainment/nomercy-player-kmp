// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.device.ReasonCode
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.PlayerErrorEvent
import tv.nomercy.player.core.media.PlaylistItem
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.core.ports.EngineFailure
import tv.nomercy.player.core.ports.LostPiece
import tv.nomercy.player.testing.FakeMediaBackend
import tv.nomercy.player.testing.TestItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A piece of a finished source that is not there is stepped over, and three in a row end the item. */
class MissingPieceRecoveryTest {
	private val backend = FakeMediaBackend()
	private val errors: MutableList<PlayerErrorEvent> = mutableListOf()
	private val warnings: MutableList<PlayerErrorEvent> = mutableListOf()

	private suspend fun TestScope.loaded(item: PlaylistItem = TestItem("a")) {
		val player = ComposedPlayer(backend = backend, scope = backgroundScope)
		player.on(CoreEvents.Error) { errors += it }
		player.on(CoreEvents.Warning) { warnings += it }
		player.queue(listOf(item))
		player.setup()
		player.play()
		backend.durationValue = 60.0
		runCurrent()
	}

	private fun TestScope.lose(
		startSeconds: Double,
		endSeconds: Double,
	) {
		val failure = EngineFailure(MEDIA_ABSENT, httpStatus = 404, ReasonCode.SOURCE_MISSING)
		failure.lostPiece = LostPiece(startSeconds, endSeconds)
		backend.fire(CanonicalBackendEvent.ERROR, failure)
		runCurrent()
	}

	@Test
	fun aPieceThatIsNotThereIsSteppedOverAndTold() =
		runTest {
			loaded()
			lose(20.0, 26.0)

			assertEquals(26_000L, backend.loadedOptions.last().startPositionMs)
			assertEquals(listOf(MEDIA_ABSENT), warnings.map { it.code })
			assertEquals(ReasonCode.SOURCE_MISSING, warnings.single().reason)
			assertEquals(emptyList(), errors)
		}

	@Test
	fun theThirdPieceInARowEndsTheItem() =
		runTest {
			loaded()
			lose(0.0, 6.0)
			lose(6.0, 12.0)
			assertEquals(emptyList(), errors)
			lose(12.0, 18.0)

			assertEquals(ReasonCode.SOURCE_MISSING, errors.single().reason)
			assertEquals(2, warnings.size)
		}

	@Test
	fun piecesFarApartAreNotInARow() =
		runTest {
			loaded()
			lose(0.0, 6.0)
			lose(18.0, 24.0)
			lose(36.0, 42.0)

			assertEquals(emptyList(), errors)
			assertEquals(3, warnings.size)
		}

	@Test
	fun theLastPieceEndsTheItem() =
		runTest {
			loaded()
			lose(54.0, 60.0)

			assertEquals(ReasonCode.SOURCE_MISSING, errors.single().reason)
			assertEquals(emptyList(), warnings)
		}

	@Test
	fun theEngineIsToldThatASourceIsMadeWhilePlaying() =
		runTest {
			loaded(LiveItem())

			assertTrue(backend.loadedOptions.last().sourceNow.isMadeNow)
		}

	private class LiveItem : PlaylistItem by TestItem("live") {
		override val madeWhilePlaying: Boolean get() = true
	}
}

private const val MEDIA_ABSENT = "core:stream/media-absent"
