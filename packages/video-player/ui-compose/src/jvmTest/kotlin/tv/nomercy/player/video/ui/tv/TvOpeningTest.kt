// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.tv

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.core.ports.LoadOptions
import tv.nomercy.player.testing.FakeVideoBackend
import tv.nomercy.player.video.NMVideoPlayer
import tv.nomercy.player.video.ui.chrome.ChromeTestEpisode
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class TvOpeningTest {
	private class Opening : FakeVideoBackend() {
		val ready = CompletableDeferred<Unit>()

		override suspend fun load(
			url: String,
			opts: LoadOptions,
		) {
			fire(CanonicalBackendEvent.LOAD_START)
			withTimeout(OPEN_LIMIT) { ready.await() }
			super.load(url, opts)
		}
	}

	@Test
	fun onePressWhileOpeningPlaysExactlyOnceAndAStallKeepsTheBarsClosed() =
		runSkikoComposeUiTest(size = Size(960f, 540f)) {
			val backend = Opening()
			val player = NMVideoPlayer(backend)
			val strings = TvChromeStrings()
			setContent {
				val chrome = rememberTvChrome(player)
				LaunchedEffect(player) {
					player.setup(PlayerConfig())
					player.load(ChromeTestEpisode())
				}
				NMTvPlayerView(chrome.controller, chrome.transport, chrome.content, strings, player = player)
			}
			onNodeWithContentDescription(strings.play).assertIsFocused()
			onNodeWithText(strings.loading).assertDoesNotExist()
			onRoot().performKeyInput { pressKey(Key.Enter) }
			assertEquals(0, backend.playCount)
			backend.ready.complete(Unit)
			waitForIdle()
			assertEquals(1, backend.playCount)
			backend.tick(2.0)
			assertEquals(2.0, player.time())
			backend.fire(CanonicalBackendEvent.WAITING)
			onNodeWithText(strings.buffering).assertExists()
			onNodeWithTag(BOTTOM_BAR_TAG).assertDoesNotExist()
			backend.fire(CanonicalBackendEvent.PLAYING)
			onNodeWithText(strings.buffering).assertDoesNotExist()
		}

	private companion object {
		const val OPEN_LIMIT = 30_000L
	}
}
