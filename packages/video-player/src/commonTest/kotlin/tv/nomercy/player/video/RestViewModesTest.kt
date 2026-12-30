// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video

import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.controllers.InMemoryStorage
import tv.nomercy.player.testing.FakeVideoBackend
import kotlin.test.Test
import kotlin.test.assertEquals

class RestViewModesTest {
	private fun player() = NMVideoPlayer(FakeVideoBackend(), storage = InMemoryStorage())

	// picture/fullscreen-state
	@Test
	fun fullscreenOnlyChangesThePlayerThatEnteredIt() =
		runTest {
			val other = player()
			val player = player()
			val changes = mutableListOf<Boolean>()
			try {
				other.on(VideoEvents.Fullscreen) { changes += it.active }
				player.fullscreen(true)
				assertEquals(FullscreenState.ON, player.fullscreen())
				assertEquals(FullscreenState.OFF, other.fullscreen())
				player.fullscreen(false)
				assertEquals(emptyList(), changes)
			} finally {
				player.dispose()
				other.dispose()
			}
		}

	// picture/pip-fullscreen, picture/exclusive-modes
	@Test
	fun switchingModesAnnouncesTheExitBeforeTheNextEntry() =
		runTest {
			val player = player()
			val changes = mutableListOf<String>()
			try {
				player.on(VideoEvents.Pip) { changes += "floating ${it.active}" }
				player.on(VideoEvents.Fullscreen) { changes += "fullscreen ${it.active}" }
				player.pip(true)
				player.fullscreen(true)
				val floatingAfterEntry = player.pip()
				player.pip(true)
				assertEquals(
					listOf("floating true", "floating false", "fullscreen true", "fullscreen false", "floating true"),
					changes,
				)
				assertEquals(PipState.OFF, floatingAfterEntry)
				assertEquals(FullscreenState.OFF, player.fullscreen())
				assertEquals(PipState.ON, player.pip())
			} finally {
				player.dispose()
			}
		}

	// picture/pip-detach
	@Test
	fun removingThePlayerAnnouncesTheEndOfFloatingVideo() =
		runTest {
			val player = player()
			val changes = mutableListOf<Boolean>()
			player.on(VideoEvents.Pip) { changes += it.active }
			player.pip(true)
			player.dispose()
			assertEquals(listOf(true, false), changes)
			assertEquals(PipState.OFF, player.pip())
		}
}
