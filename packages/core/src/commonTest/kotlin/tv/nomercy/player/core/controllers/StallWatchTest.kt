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
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.PlayerErrorEvent
import tv.nomercy.player.core.media.PlaylistItem
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.testing.FakeVideoBackend
import kotlin.test.Test
import kotlin.test.assertEquals

private data class Clip(
	override val url: String,
	override val madeWhilePlaying: Boolean = false,
	override val id: String = "clip",
	override val title: String? = null,
) : PlaylistItem

private const val FILE = "https://example.com/film.mp4"
private const val PLAYLIST = "https://example.com/film.m3u8"

private class QuietLine : FakeVideoBackend() {
	var isAway: Boolean = false
	var played: Double = 0.0
	var held: Double = 0.0

	override val isLineAway: Boolean get() = isAway

	override fun currentTime(): Double = played

	override fun buffered(): Double = held
}

/** A line that brings nothing ends in an error, whatever kind the source is. */
class StallWatchTest {
	private val engine = QuietLine()
	private val errors: MutableList<PlayerErrorEvent> = mutableListOf()

	private suspend fun TestScope.waiting(clip: Clip): ComposedPlayer {
		val player = ComposedPlayer(backend = engine, video = engine, scope = backgroundScope)
		player.on(CoreEvents.Error) { errors += it }
		player.setup(PlayerConfig())
		player.load(clip)
		player.transport.play()
		engine.fire(CanonicalBackendEvent.WAITING)
		runCurrent()
		return player
	}

	private fun TestScope.after(seconds: Int) {
		advanceTimeBy(seconds * 1000L + 1)
		runCurrent()
	}

	private fun TestScope.endsAfterTheSilentLimit() {
		after(44)
		assertEquals(emptyList(), errors)
		after(2)
		assertEquals(
			listOf("core:network/stalled" to ReasonCode.NETWORK_UNREACHABLE),
			errors.map { it.code to it.reason },
		)
	}

	@Test
	fun threeSilentSecondsAreToldOnceAsStalled() =
		runTest {
			val player = waiting(Clip(FILE))
			var told = 0
			player.on(CoreEvents.BackendStalled) { told += 1 }

			after(2)
			assertEquals(0, told)
			after(30)
			assertEquals(1, told)
		}

	@Test
	fun anEngineThatSaidStalledItselfIsNotRepeated() =
		runTest {
			val player = waiting(Clip(FILE))
			var told = 0
			player.on(CoreEvents.BackendStalled) { told += 1 }

			engine.fire(CanonicalBackendEvent.STALLED)
			after(30)

			assertEquals(1, told)
		}

	@Test
	fun aFinishedFileThatStaysSilentEnds() =
		runTest {
			waiting(Clip(FILE))
			endsAfterTheSilentLimit()
		}

	@Test
	fun aFinishedPlaylistThatStaysSilentEnds() =
		runTest {
			waiting(Clip(PLAYLIST))
			endsAfterTheSilentLimit()
		}

	@Test
	fun aSourceThatIsStillMadeAndStaysSilentEnds() =
		runTest {
			waiting(Clip(PLAYLIST, madeWhilePlaying = true))
			endsAfterTheSilentLimit()
		}

	@Test
	fun aLineThatIsAwayGetsTheLongerLimit() =
		runTest {
			engine.isAway = true
			waiting(Clip(FILE))
			after(139)
			assertEquals(emptyList(), errors)
			after(2)
			assertEquals(listOf("core:network/stalled"), errors.map { it.code })
		}

	@Test
	fun onlyBytesThatArriveStartTheCountAgain() =
		runTest {
			waiting(Clip(FILE))
			repeat(5) { step ->
				after(30)
				engine.held = 1.0 + step
				engine.played = engine.held
			}
			assertEquals(emptyList(), errors)
			after(20)
			engine.fire(CanonicalBackendEvent.LOAD_START)
			engine.fire(CanonicalBackendEvent.WAITING)
			after(30)
			assertEquals(1, errors.size, "a new request is no byte")
		}

	@Test
	fun aPauseOfTheViewerIsNoStall() =
		runTest {
			val player = waiting(Clip(FILE))
			after(30)
			player.transport.pause()
			engine.fire(CanonicalBackendEvent.PAUSE)
			after(600)

			assertEquals(emptyList(), errors)
		}

	@Test
	fun aLineThatDiesWithALittleBufferedEnds() =
		runTest {
			engine.held = 2.0
			waiting(Clip(PLAYLIST))
			endsAfterTheSilentLimit()
		}

	@Test
	fun aLineThatOnlyTricklesIsToldOnceAndPlaysOn() =
		runTest {
			val player = waiting(Clip(FILE))
			val warnings: MutableList<PlayerErrorEvent> = mutableListOf()
			player.on(CoreEvents.Warning) { warnings += it }
			repeat(4) {
				after(1)
				engine.held += 0.1
			}
			assertEquals(emptyList(), warnings)
			repeat(20) {
				after(1)
				engine.held += 0.1
			}

			assertEquals(
				listOf("core:network/slow-line" to ReasonCode.LINE_TOO_SLOW),
				warnings.map { it.code to it.reason },
			)
			assertEquals(emptyList(), errors)
		}

	@Test
	fun aPlayerThatHoldsDataAheadIsNotStalled() =
		runTest {
			engine.held = 30.0
			waiting(Clip(FILE))
			after(600)

			assertEquals(emptyList(), errors)
		}
}
