// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runComposeUiTest
import tv.nomercy.player.core.player.PlayerPhase
import tv.nomercy.player.video.NMVideoPlayer
import tv.nomercy.player.video.ui.chrome.ChromeTestItem
import tv.nomercy.player.video.ui.chrome.RecordingVideoBackend
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class KnownHostViewJvmTest {
	// lifetime/return-view
	@Test
	fun closingPlaybackKeepsTheSameHostOwnedViewInPlace() =
		runComposeUiTest {
			val backend = RecordingVideoBackend()
			val player = NMVideoPlayer(backend)
			val surface = VideoSurface(backend)
			player.setup()
			player.queue(listOf(ChromeTestItem()))
			player.play()
			setContent { PlayerSurface(surface, Modifier.fillMaxSize().testTag("picture")) }
			val view = onNodeWithTag("picture").assertIsDisplayed().fetchSemanticsNode()

			player.dispose()
			waitForIdle()

			assertEquals(PlayerPhase.DISPOSED, player.phase())
			val retained = onNodeWithTag("picture").assertIsDisplayed().fetchSemanticsNode()
			assertEquals(view.id, retained.id)
			assertEquals(view.boundsInRoot, retained.boundsInRoot)
		}
}
