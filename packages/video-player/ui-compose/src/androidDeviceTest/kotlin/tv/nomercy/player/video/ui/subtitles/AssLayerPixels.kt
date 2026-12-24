// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.subtitles

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.platform.app.InstrumentationRegistry
import tv.nomercy.player.video.ass.AssPlatformContext
import tv.nomercy.player.video.ass.AssRenderers
import tv.nomercy.player.video.subtitles.AssRenderer

internal const val SCREEN_TAG: String = "subtitle-screen"
internal const val PIXEL_TIMEOUT_MS: Long = 10_000

internal fun deviceRenderer(): AssRenderer {
	val context = InstrumentationRegistry.getInstrumentation().targetContext
	return checkNotNull(AssRenderers.create(AssPlatformContext(context))) {
		AssRenderers.whyUnavailable().toString()
	}
}

internal fun ComposeContentTestRule.screenPixels(): PixelMap =
	onNodeWithTag(SCREEN_TAG).captureToImage().toPixelMap()

internal fun ComposeContentTestRule.centerColor(): Int {
	val pixels = screenPixels()
	return pixels[pixels.width / 2, pixels.height / 2].toArgb()
}

internal fun ComposeContentTestRule.awaitCenterColor(color: Color) {
	waitUntil(PIXEL_TIMEOUT_MS) { centerColor() == color.toArgb() }
}
