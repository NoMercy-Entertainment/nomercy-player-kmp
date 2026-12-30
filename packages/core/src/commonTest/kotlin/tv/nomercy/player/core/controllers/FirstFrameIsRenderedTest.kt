// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.testing.FakeMediaBackend
import tv.nomercy.player.testing.TestItem
import kotlin.test.Test
import kotlin.test.assertEquals

// FirstFrame is a picture on screen, not the engine saying it is playing.
class FirstFrameIsRenderedTest {
	private class FrameSignalBackend : FakeMediaBackend() {
		override val reportsRenderedFirstFrame: Boolean = true
	}

	private suspend fun started(backend: FakeMediaBackend): Int {
		val player = ComposedPlayer(backend = backend)
		var count = 0
		player.on(CoreEvents.FirstFrame) { count += 1 }
		player.queue(listOf(TestItem("a")))
		player.setup()
		player.play()
		backend.fire(CanonicalBackendEvent.PLAYING)
		return count
	}

	// events-and-options/first-frame
	@Test
	fun metadataPrecedesTheFirstRenderedFrameAndPlayingIsNotAFrame() =
		runTest {
			val backend = FrameSignalBackend()
			val player = ComposedPlayer(backend = backend)
			val order = mutableListOf<String>()
			player.on(CoreEvents.BackendLoaded) { order += "metadata" }
			player.on(CoreEvents.FirstFrame) { order += "frame" }
			player.queue(listOf(TestItem("a")))
			player.setup()
			player.play()

			backend.fire(CanonicalBackendEvent.PLAYING)
			assertEquals(listOf("metadata"), order)

			backend.fire(CanonicalBackendEvent.FIRST_FRAME_RENDERED)
			assertEquals(listOf("metadata", "frame"), order)

			backend.fire(CanonicalBackendEvent.FIRST_FRAME_RENDERED)
			assertEquals(listOf("metadata", "frame"), order)
		}

	@Test
	fun aNewItemGetsItsOwnFirstFrame() =
		runTest {
			val backend = FrameSignalBackend()
			val player = ComposedPlayer(backend = backend)
			var count = 0
			player.on(CoreEvents.FirstFrame) { count += 1 }
			player.queue(listOf(TestItem("a")))
			player.setup()
			player.play()

			backend.fire(CanonicalBackendEvent.FIRST_FRAME_RENDERED)
			backend.fire(CanonicalBackendEvent.LOAD_START)
			backend.fire(CanonicalBackendEvent.FIRST_FRAME_RENDERED)

			assertEquals(2, count)
		}

	private suspend fun heard(backend: FakeMediaBackend): MutableList<String> {
		val player = ComposedPlayer(backend = backend)
		val heard: MutableList<String> = mutableListOf()
		player.on(CoreEvents.FirstFrame) { heard += "firstFrame" }
		player.on(CoreEvents.Playing) { heard += "playing" }
		player.queue(listOf(TestItem("a")))
		player.setup()
		player.play()
		return heard
	}

	@Test
	fun playingWaitsForTheFirstFrame() =
		runTest {
			val backend = FrameSignalBackend()
			val heard: MutableList<String> = heard(backend)
			assertEquals(emptyList(), heard)

			backend.fire(CanonicalBackendEvent.FIRST_FRAME_RENDERED)
			assertEquals(listOf("firstFrame", "playing"), heard)

			// A resume: the picture is already there.
			backend.fire(CanonicalBackendEvent.PLAYING)
			assertEquals(listOf("firstFrame", "playing", "playing"), heard)
		}

	@Test
	fun anItemWithNoPictureIsPlayingOnceThePositionHasMovedASecond() =
		runTest {
			val backend = FrameSignalBackend()
			val heard: MutableList<String> = heard(backend)

			backend.currentTimeValue = 0.5
			backend.fire(CanonicalBackendEvent.TIME_UPDATE)
			assertEquals(emptyList(), heard)

			backend.currentTimeValue = 1.0
			backend.fire(CanonicalBackendEvent.TIME_UPDATE)
			assertEquals(listOf("playing"), heard)
		}

	@Test
	fun anEngineWithNoFrameSignalStillGetsFirstFrameOnPlaying() =
		runTest {
			assertEquals(1, started(FakeMediaBackend()))
		}
}
