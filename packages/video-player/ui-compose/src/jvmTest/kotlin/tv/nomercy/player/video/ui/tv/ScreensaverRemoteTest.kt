// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.tv

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import tv.nomercy.player.ui.screensaverKeyGate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

@OptIn(ExperimentalTestApi::class)
class ScreensaverRemoteTest {
	private val fixture = ScreenFixture()
	private var showing by mutableStateOf(true)
	private val delivered = mutableListOf<KeyEventType>()

	@Test
	fun upWakesWithoutLeavingPlay() = wake(Key.DirectionUp)

	@Test
	fun selectWakesWithoutStartingPlayback() = wake(Key.Enter)

	private fun wake(key: Key) =
		runSkikoComposeUiTest(size = Size(960f, 540f)) {
			setContent {
				val window = Modifier.screensaverKeyGate(showing) { showing = false }
				val root =
					window.onPreviewKeyEvent { event ->
						delivered.add(event.type)
						false
					}
				NMTvPlayerView(fixture.controller, fixture.transport, fixture.content, fixture.strings, root)
			}
			val play = onNodeWithContentDescription(fixture.strings.play)
			play.assertIsFocused()
			onRoot().performKeyInput { keyDown(key) }
			waitForIdle()
			onRoot().performKeyInput { keyUp(key) }
			assertEquals(emptyList(), delivered)
			assertFalse(showing)
			play.assertIsFocused()
			assertEquals(0, fixture.backend.plays)
			onRoot().performKeyInput { pressKey(Key.Enter) }
			assertEquals(listOf(KeyEventType.KeyDown, KeyEventType.KeyUp), delivered)
			assertEquals(1, fixture.backend.plays)
		}
}
