// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video

import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.plugins.message.MessagePlugin
import tv.nomercy.player.testing.FakeVideoBackend
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SameNameAsWebVideoTest {
	private suspend fun player(): NMVideoPlayer =
		NMVideoPlayer(FakeVideoBackend()).also {
			it.setup()
			it.ready().await()
		}

	@Test
	fun aViewModeAnswersTheWebsNamedState() =
		runTest {
			val subject = player()

			assertEquals<Any>(FullscreenState.OFF, subject.fullscreen())
			assertEquals<Any>(PipState.OFF, subject.pip())
			assertEquals<Any>(TheaterState.OFF, subject.theater())

			subject.fullscreen(true)
			assertEquals<Any>(FullscreenState.ON, subject.fullscreen())
			subject.pip(true)
			assertEquals<Any>(FullscreenState.OFF, subject.fullscreen())
			assertEquals<Any>(PipState.ON, subject.pip())
		}

	@Test
	fun theOldMessageCallsLandInTheMessagePlugin() =
		runTest {
			val subject = player()
			val plugin = MessagePlugin()
			subject.addPlugin(plugin)

			subject.message("Skipping intro", ms = 0.0)
			assertEquals("Skipping intro", plugin.toast.value)

			subject.clearMessage()
			assertNull(plugin.toast.value)
		}
}
