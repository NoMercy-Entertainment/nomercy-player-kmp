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

			awaitDrawing(renderer, FITTED, WHOLE)
			mode = Stretching.Fill
			awaitDrawing(renderer, PANE, WHOLE)
			mode = Stretching.ExactFit
			awaitDrawing(renderer, PANE, CROPPED)
			mode = Stretching.Uniform
			awaitDrawing(renderer, FITTED, WHOLE)
		}

	private fun ComposeUiTest.awaitDrawing(
		renderer: WidescreenRenderer,
		size: IntSize,
		picture: IntSize,
	) {
		waitUntil("libass draws at $size with a cropped picture of $picture", TIMEOUT_MS) {
			renderer.drawnAt == size && renderer.picture == picture
		}
	}
}

private class WidescreenRenderer : AssRenderer by BurstRenderer() {
	@Volatile
	var drawnAt: IntSize = IntSize.Zero
		private set

	@Volatile
	var picture: IntSize = WHOLE
		private set

	override fun storageSize(): AssSize = AssSize(1280, 720)

	override fun pictureSize(
		width: Int,
		height: Int,
	) {
		picture = IntSize(width, height)
	}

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

// The same picture zoomed until it covers the height of the pane.
private val CROPPED = IntSize(1138, 640)
private val WHOLE = IntSize.Zero

private const val TIMEOUT_MS = 10_000L
