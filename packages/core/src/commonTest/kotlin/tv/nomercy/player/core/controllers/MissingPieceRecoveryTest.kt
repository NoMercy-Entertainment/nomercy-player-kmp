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
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.device.ReasonCode
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.PlayerErrorEvent
import tv.nomercy.player.core.media.PlaylistItem
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.core.ports.EngineFailure
import tv.nomercy.player.core.ports.LostPiece
import tv.nomercy.player.core.ports.SkippedPiece
import tv.nomercy.player.testing.FakeMediaBackend
import tv.nomercy.player.testing.TestItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A piece of a finished source that is not there is stepped over, and three in a row end the item. */
@OptIn(ExperimentalCoroutinesApi::class)
class MissingPieceRecoveryTest {
	private val backend = FakeMediaBackend()
	private val errors: MutableList<PlayerErrorEvent> = mutableListOf()
	private val warnings: MutableList<PlayerErrorEvent> = mutableListOf()

	private suspend fun TestScope.loaded(item: PlaylistItem = TestItem("a")): ComposedPlayer {
		val player = ComposedPlayer(backend = backend, scope = backgroundScope)
		player.on(CoreEvents.Error) { errors += it }
		player.on(CoreEvents.Warning) { warnings += it }
		player.queue(listOf(item))
		player.setup()
		player.play()
		backend.durationValue = 60.0
		runCurrent()
		return player
	}

	private fun reportGap(
		startSeconds: Double,
		endSeconds: Double,
	) {
		val failure = EngineFailure(MEDIA_ABSENT, httpStatus = 404, ReasonCode.SOURCE_MISSING)
		failure.lostPiece = LostPiece(startSeconds, endSeconds)
		backend.fire(CanonicalBackendEvent.ERROR, failure)
	}

	private fun TestScope.lose(
		startSeconds: Double,
		endSeconds: Double,
	) {
		reportGap(startSeconds, endSeconds)
		runCurrent()
	}

	// seek/override-gap
	@Test
	fun aManualSeekSupersedesThePendingJumpOverAMissingPiece() =
		runTest {
			val player = loaded()
			reportGap(20.0, 26.0)
			assertEquals(MEDIA_ABSENT, warnings.single().code)
			player.time(45.0)
			runCurrent()

			assertEquals(45.0, player.time())
			assertEquals(emptyList(), backend.loadedOptions.drop(1).map { it.startPositionMs })
		}

	// errors/recoverable-stream
	@Test
	fun aPieceThatIsNotThereIsSteppedOverAndTold() =
		runTest {
			val player = loaded()
			val failed = mutableListOf<String>()
			player.on(CoreEvents.ItemFailed) { failed += it.item.id }
			lose(20.0, 26.0)

			assertEquals(emptyList(), failed)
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
			assertEquals(3, warnings.size)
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
	fun aMissingTailPlaysUpToTheGapOnEveryPass() =
		runTest {
			val player = loaded()
			val failed = mutableListOf<String>()
			player.on(CoreEvents.ItemFailed) { failed += it.error.code }
			backend.currentTimeValue = 45.0
			backend.bufferedValue = 54.0
			lose(54.0, 60.0)
			assertEquals(listOf(MEDIA_ABSENT), warnings.map { it.code })
			assertEquals(emptyList(), failed)
			assertEquals(0, backend.pauseCount)

			repeat(2) { pass ->
				backend.currentTimeValue = 53.0
				backend.fire(CanonicalBackendEvent.TIME_UPDATE)
				assertEquals(pass, failed.size)
				backend.currentTimeValue = 54.0
				backend.fire(CanonicalBackendEvent.TIME_UPDATE)
				backend.fire(CanonicalBackendEvent.ENDED)
				assertEquals(pass + 1, backend.pauseCount)
				assertEquals(List(pass + 1) { MEDIA_ABSENT }, failed)
				if (pass == 0) {
					player.time(30.0)
					player.play()
				}
			}
			assertTrue(errors.all { it.reason == ReasonCode.SOURCE_MISSING })
		}

	@Test
	fun playAtTheGapFailsTheItemAgain() =
		runTest {
			val player = loaded()
			val failed = mutableListOf<String>()
			player.on(CoreEvents.ItemFailed) { failed += it.error.code }
			backend.currentTimeValue = 45.0
			backend.bufferedValue = 54.0
			lose(54.0, 60.0)
			backend.currentTimeValue = 54.0
			backend.fire(CanonicalBackendEvent.TIME_UPDATE)

			player.play()
			backend.fire(CanonicalBackendEvent.WAITING)

			assertEquals(List(2) { MEDIA_ABSENT }, failed)
			assertEquals(2, backend.pauseCount)
		}

	@Test
	fun aSeekPastAGapInTheMiddlePlaysOn() =
		runTest {
			val player = loaded()
			var ends = 0
			player.on(CoreEvents.Ended) { ends++ }
			backend.currentTimeValue = 10.0
			backend.bufferedValue = 12.0
			lose(12.0, 18.0)
			lose(18.0, 24.0)
			lose(24.0, 30.0)
			backend.currentTimeValue = 12.0
			backend.fire(CanonicalBackendEvent.TIME_UPDATE)
			assertEquals(1, backend.pauseCount)

			player.time(40.0)
			backend.currentTimeValue = 40.0
			backend.fire(CanonicalBackendEvent.TIME_UPDATE)
			backend.currentTimeValue = 60.0
			backend.fire(CanonicalBackendEvent.ENDED)

			assertEquals(1, backend.pauseCount)
			assertEquals(1, ends)
		}

	@Test
	fun aMissingMiddlePieceDoesNotTurnRoundingAtTheEndIntoAFailure() =
		runTest {
			val player = loaded()
			var ends = 0
			player.on(CoreEvents.Ended) { ends++ }
			backend.fire(CanonicalBackendEvent.SOURCE_PIECE_LOST, SkippedPiece(isLast = false))
			backend.currentTimeValue = 59.1
			backend.fire(CanonicalBackendEvent.ENDED)

			assertEquals(1, ends)
			assertEquals(listOf(MEDIA_ABSENT), warnings.map { it.code })
			assertEquals(emptyList(), errors)
		}

	@Test
	fun theLastRefusedPieceFailsEvenWhenTheEngineShortensItsLength() =
		runTest {
			val player = loaded()
			var ends = 0
			player.on(CoreEvents.Ended) { ends++ }
			backend.fire(CanonicalBackendEvent.SOURCE_PIECE_LOST, SkippedPiece(isLast = true))
			backend.durationValue = 54.0
			backend.currentTimeValue = 54.0
			backend.fire(CanonicalBackendEvent.ENDED)

			assertEquals(0, ends)
			assertEquals(ReasonCode.SOURCE_MISSING, errors.single().reason)
			assertEquals(MEDIA_ABSENT, errors.single().code)
		}

	@Test
	fun aLiveStreamThatEndsAfterALostPieceIsNotAFailure() =
		runTest {
			val player = loaded()
			var ends = 0
			player.on(CoreEvents.Ended) { ends++ }
			backend.durationValue = Double.POSITIVE_INFINITY
			backend.fire(CanonicalBackendEvent.SOURCE_PIECE_LOST, Unit)
			backend.currentTimeValue = 90.0

			backend.fire(CanonicalBackendEvent.ENDED)

			assertEquals(1, ends)
		}

	@Test
	fun aRepeatedRefusalWhilePlayingTheBufferWarnsOnce() =
		runTest {
			loaded()
			backend.bufferedValue = 54.0
			lose(54.0, 60.0)
			lose(54.0, 60.0)
			assertEquals(listOf(MEDIA_ABSENT), warnings.map { it.code })
			assertEquals(emptyList(), errors)
		}

	@Test
	fun aNewLoadForgetsTheGapEvenForTheSameItem() =
		runTest {
			val player = loaded()
			backend.bufferedValue = 54.0
			lose(54.0, 60.0)
			player.load(TestItem("a"))
			backend.currentTimeValue = 55.0
			backend.fire(CanonicalBackendEvent.TIME_UPDATE)
			assertEquals(emptyList(), errors)
		}

	@Test
	fun aSkippedPieceOnlyFailsAnEngineThatEndsShort() =
		runTest {
			val player = loaded()
			var ends = 0
			player.on(CoreEvents.Ended) { ends++ }
			backend.fire(CanonicalBackendEvent.SOURCE_PIECE_LOST, 20.0)
			backend.currentTimeValue = 60.0
			backend.fire(CanonicalBackendEvent.ENDED)
			assertEquals(1, ends)
			player.load(TestItem("a"))
			backend.fire(CanonicalBackendEvent.SOURCE_PIECE_LOST, 30.0)
			backend.currentTimeValue = 54.0
			backend.fire(CanonicalBackendEvent.ENDED)
			assertEquals(1, ends)
			assertEquals(listOf(MEDIA_ABSENT), errors.map { it.code })
		}

	@Test
	fun theLastPieceEndsTheItem() =
		runTest {
			loaded()
			lose(54.0, 60.0)

			assertEquals(ReasonCode.SOURCE_MISSING, errors.single().reason)
			assertEquals(listOf(MEDIA_ABSENT), warnings.map { it.code })
			assertEquals(1, backend.pauseCount)
		}

	@Test
	fun theEngineIsToldThatASourceIsMadeWhilePlaying() =
		runTest {
			loaded(LiveItem())

			val options = backend.loadedOptions.last()
			assertTrue(options.sourceNow.isMadeNow)
		}

	private class LiveItem : PlaylistItem by TestItem("live") {
		override val madeWhilePlaying: Boolean get() = true
	}
}

private const val MEDIA_ABSENT = "core:stream/media-absent"
