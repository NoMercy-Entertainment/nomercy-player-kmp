// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.errors.StateError
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.core.ports.LoadOptions
import tv.nomercy.player.testing.FakeMediaBackend
import tv.nomercy.player.testing.TestItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

// When the player says the media is ready.
//
// The answer has to be "when the engine holds the source", not "when it has
// started playing", and the difference is not cosmetic: everything that
// continues a load waits on this — hiding a poster, restoring a saved position,
// reconciling to a server's position before starting. Waiting on a signal that
// only arrives once playback has begun is a deadlock in every one of those.
class MediaReadyTest {
	private class Rig(
		val player: ComposedPlayer,
		val backend: FakeMediaBackend,
	) {
		val order: MutableList<String> = mutableListOf()
	}

	private suspend fun rig(backend: FakeMediaBackend = FakeMediaBackend()): Rig {
		val player = ComposedPlayer(backend = backend)
		val rig = Rig(player, backend)

		player.on(CoreEvents.MediaReady) { rig.order += "ready" }
		player.on(CoreEvents.Playing) { rig.order += "playing" }

		player.queue(listOf(TestItem("a"), TestItem("b")))
		player.setup()
		return rig
	}

	// An engine that answers load() at once and reads the file afterwards, as the real ones do.
	private open class OpeningBackend : FakeMediaBackend() {
		override suspend fun load(
			url: String,
			opts: LoadOptions,
		) {
			fire(CanonicalBackendEvent.LOAD_START)
		}
	}

	@Test
	fun pausingAfterCanPlayNeedsNoSecondPauseFromTheEngine() =
		runTest {
			val engine =
				object : OpeningBackend() {
					override suspend fun play() = fire(CanonicalBackendEvent.CAN_PLAY)

					override fun pause() = Unit
				}
			val rig = rig(engine)
			rig.player.play()
			rig.player.pause()
			assertEquals(listOf("ready"), rig.order)
		}

	@Test
	fun refusingPlayLeavesEachOpenedQueueTitleReadyOnce() =
		runTest {
			val rig = rig(OpeningBackend())
			rig.player.on(CoreEvents.BeforePlay) { it.preventDefault() }
			rig.player.item("a", true)
			rig.backend.fire(CanonicalBackendEvent.CAN_PLAY)
			rig.player.next()
			rig.backend.fire(CanonicalBackendEvent.CAN_PLAY)
			rig.backend.fire(CanonicalBackendEvent.CAN_PLAY)
			assertEquals(listOf("ready", "ready"), rig.order)
		}

	@Test
	fun readyWaitsForTheLengthOfTheItem() =
		runTest {
			val rig: Rig = rig(OpeningBackend())
			rig.player.on(CoreEvents.Duration) { rig.order += "duration" }
			rig.player.load(TestItem("a"))
			assertEquals(emptyList(), rig.order)

			rig.backend.durationValue = 60.0
			rig.backend.fire(CanonicalBackendEvent.DURATION_CHANGE)

			assertEquals(listOf("duration", "ready"), rig.order)
		}

	@Test
	fun aLiveStreamIsReadyWithoutALength() =
		runTest {
			val rig: Rig = rig(OpeningBackend())
			rig.player.load(TestItem("a"))

			rig.backend.fire(CanonicalBackendEvent.CAN_PLAY)

			assertEquals(listOf("ready"), rig.order)
		}

	@Test
	fun aLoadReportsReadyWithoutBeingPlayed() =
		runTest {
			val rig: Rig = rig()

			rig.player.load(TestItem("a"))

			assertEquals(listOf("ready"), rig.order)
		}

	@Test
	fun playingAnEmptyPlayerReportsReadyBeforePlaying() =
		runTest {
			val rig: Rig = rig()

			rig.player.play()

			assertEquals(listOf("ready", "playing"), rig.order)
		}

	@Test
	fun playAskedWhileTheItemLoadsReportsReadyBeforePlaying() =
		runTest {
			val rig: Rig = rig(OpeningBackend())
			rig.player.load(TestItem("a"))
			// The fake engine says `playing` from inside play().
			rig.player.play()

			assertEquals(listOf("ready", "playing"), rig.order)
		}

	@Test
	fun playingSomethingAlreadyLoadedDoesNotReportReadyTwice() =
		runTest {
			// Pause and play again, and nothing was loaded. A second announcement
			// there would restart every continuation waiting on one — for Connect
			// that is a re-seek to a stale server position on every resume.
			val rig: Rig = rig()
			rig.player.load(TestItem("a"))
			rig.order.clear()

			rig.player.play()

			assertTrue(rig.order.none { it == "ready" }, "the order was ${rig.order}")
		}

	@Test
	fun everyLoadReportsItsOwnReady() =
		runTest {
			// Once per load, not once per player. A second track that never
			// announced itself leaves anything waiting on the continuation stuck on
			// the first one — which on a queue is every track after the first.
			val rig: Rig = rig()

			rig.player.load(TestItem("a"))
			rig.player.load(TestItem("b"))

			assertEquals(listOf("ready", "ready"), rig.order)
		}

	@Test
	fun aPlayerWithNoEngineRefusesTheLoadRatherThanReportingReady() =
		runTest {
			// This asserted the opposite, so that a caller awaiting readiness would
			// not wait forever. It does not wait forever now either — it is told
			// what is wrong instead of being told the media is ready when nothing
			// loaded, which is what the web does and the more useful of the two.
			val player = ComposedPlayer(backend = null)
			val seen: MutableList<String> = mutableListOf()
			player.on(CoreEvents.MediaReady) { seen += "ready" }
			player.setup()

			assertFailsWith<StateError> { player.load(TestItem("a")) }

			assertEquals(emptyList(), seen)
		}

	@Test
	fun aRefusedLoadDoesNotReportReady() =
		runTest {
			val rig: Rig = rig()
			rig.player.on(CoreEvents.BeforeLoad) { it.preventDefault() }

			rig.player.load(TestItem("a"))

			assertEquals(emptyList(), rig.order)
		}

	@Test
	fun playingWhenTheLoadIsRefusedStartsNothing() =
		runTest {
			val rig: Rig = rig()
			rig.player.on(CoreEvents.BeforeLoad) { it.preventDefault() }

			rig.player.play()

			assertEquals(emptyList(), rig.order)
			assertEquals(0, rig.backend.playCount)
		}
}
