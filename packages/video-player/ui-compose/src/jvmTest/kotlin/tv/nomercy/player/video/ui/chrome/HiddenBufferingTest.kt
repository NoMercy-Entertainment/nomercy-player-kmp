// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.chrome

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runComposeUiTest
import tv.nomercy.player.core.device.FormFactor
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.testing.FakeVideoBackend
import tv.nomercy.player.video.NMVideoPlayer
import kotlin.test.Test

@OptIn(ExperimentalTestApi::class)
class HiddenBufferingTest {
	@Test
	fun desktopKeepsTheTransportClosedDuringAStall() = stall(FormFactor.Desktop)

	@Test
	fun phoneKeepsTheTransportClosedDuringAStall() = stall(FormFactor.Phone)

	private fun stall(surface: FormFactor) =
		runComposeUiTest {
			val backend = FakeVideoBackend()
			val player = NMVideoPlayer(backend)
			setContent {
				LaunchedEffect(player) {
					player.setup()
					player.load(ChromeTestEpisode())
					player.play()
				}
				VideoChrome(player, surface, inactivityMs = HIDE)
			}
			waitForIdle()
			mainClock.autoAdvance = false
			mainClock.advanceTimeBy(HIDE + FADE)
			onNodeWithTag(TRANSPORT_BAR_TAG).assertDoesNotExist()
			backend.fire(CanonicalBackendEvent.WAITING)
			mainClock.advanceTimeBy(FADE)
			onNodeWithTag(BUFFERING_TAG).assertExists()
			onNodeWithTag(TRANSPORT_BAR_TAG).assertDoesNotExist()
			backend.fire(CanonicalBackendEvent.PLAYING)
			mainClock.advanceTimeBy(FADE)
			onNodeWithTag(BUFFERING_TAG).assertDoesNotExist()
		}

	private companion object {
		const val HIDE = 4_000L
		const val FADE = 500L
	}
}
