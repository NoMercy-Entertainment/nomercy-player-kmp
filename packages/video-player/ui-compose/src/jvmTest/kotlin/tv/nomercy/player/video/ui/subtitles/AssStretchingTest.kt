// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.subtitles

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import tv.nomercy.player.video.Stretching
import tv.nomercy.player.video.subtitles.AssRenderer
import tv.nomercy.player.video.subtitles.AssSize
import kotlin.test.Test

@OptIn(ExperimentalTestApi::class)
class AssStretchingTest {
	@Test
	fun theCuesFollowThePictureWhenTheViewerChangesTheStretchMode() =
		runComposeUiTest {
			val renderer = WidescreenRenderer()
			var mode: Stretching by mutableStateOf(Stretching.Uniform)
			setContent {
				Box(Modifier.size(PANE.width.dp, PANE.height.dp)) {
					AssSubtitleLayer(renderer, positionMs = { 0L }, stretching = mode)
				}
			}

			awaitSize(renderer, FITTED)
			mode = Stretching.Fill
			awaitSize(renderer, PANE)
			mode = Stretching.Uniform
			awaitSize(renderer, FITTED)
			mode = Stretching.ExactFit
			awaitSize(renderer, PANE)
		}

	private fun ComposeUiTest.awaitSize(
		renderer: WidescreenRenderer,
		expected: IntSize,
	) {
		waitUntil("libass draws at $expected", TIMEOUT_MS) { renderer.drawnAt == expected }
	}
}

private class WidescreenRenderer : AssRenderer by BurstRenderer() {
	@Volatile
	var drawnAt: IntSize = IntSize.Zero
		private set

	override fun storageSize(): AssSize = AssSize(1280, 720)

	override fun frameSize(
		width: Int,
		height: Int,
	) {
		drawnAt = IntSize(width, height)
	}
}

private val PANE = IntSize(320, 640)

// A 16:9 picture across the width of the pane.
private val FITTED = IntSize(320, 180)

private const val TIMEOUT_MS = 10_000L
