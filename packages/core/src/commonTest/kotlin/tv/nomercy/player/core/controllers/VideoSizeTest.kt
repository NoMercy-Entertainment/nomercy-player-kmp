// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.core.ports.VideoSize
import tv.nomercy.player.testing.FakeVideoBackend
import tv.nomercy.player.testing.TestItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class VideoSizeTest {
	private class SizedBackend : FakeVideoBackend() {
		var size: VideoSize? = null

		override fun videoSize(): VideoSize? = size

		fun announce(announced: VideoSize?) {
			size = announced
			fire(CanonicalBackendEvent.VIDEO_SIZE)
		}
	}

	private val backend = SizedBackend()
	private val player = ComposedPlayer(backend = backend)

	private suspend fun startTheFirstItem() {
		player.queue(listOf(TestItem("a"), TestItem("b")))
		player.setup()
		player.play()
		backend.announce(WIDE)
	}

	// events-and-options/resize
	@Test
	fun onlyChangedPictureDimensionsReachTheViewer() =
		runTest {
			startTheFirstItem()
			val seen = mutableListOf<VideoSize?>()
			backgroundScope.launch { player.videoSize.collect { seen += it } }
			runCurrent()
			assertEquals(WIDE, player.videoSize.value)

			for (size in listOf(WIDE.copy(), TALL, TALL.copy(), WIDE, TALL)) {
				backend.announce(size)
				runCurrent()
			}
			assertEquals(TALL, player.videoSize.value)
			assertEquals(listOf<VideoSize?>(WIDE, TALL, WIDE, TALL), seen)
			player.dispose()
		}

	@Test
	fun theNextItemStartsWithoutTheOldSize() =
		runTest {
			startTheFirstItem()
			backend.size = null

			player.next()
			assertNull(player.videoSize.value)

			backend.announce(TALL)
			assertEquals(TALL, player.videoSize.value)
		}

	// The old engine still plays between the move in the queue and the load.
	@Test
	fun aLateWordFromTheOldItemEndsWhenTheNextOneLoads() =
		runTest {
			startTheFirstItem()
			backend.fire(CanonicalBackendEvent.PLAYING)
			backend.size = null

			backend.fire(CanonicalBackendEvent.LOAD_START)

			assertNull(player.videoSize.value)
		}

	// Media3 answers "unknown" while it selects the video track again.
	@Test
	fun anEngineThatForgetsForAMomentKeepsThePictureSize() =
		runTest {
			startTheFirstItem()

			backend.announce(null)

			assertEquals(WIDE, player.videoSize.value)
		}

	@Test
	fun theSizeCarriesThePixelAspect() {
		assertEquals(VideoSize(1024, 576), VideoSize.of(720, 576, pixelAspect = 64f / 45f))
		assertNull(VideoSize.of(0, 0))
	}

	private companion object {
		val WIDE = VideoSize(1920, 1080)
		val TALL = VideoSize(1080, 1920)
	}
}
