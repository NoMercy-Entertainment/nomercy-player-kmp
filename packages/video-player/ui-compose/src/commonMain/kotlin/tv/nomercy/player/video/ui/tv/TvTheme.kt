// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.tv

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

public class TvTheme(
	public val foreground: Color = Color.White,
	public val background: Color = Color.Black,
	public val focus: Color = foreground,
	public val font: FontFamily = FontFamily.Default,
	public val clockFont: FontFamily = FontFamily.Monospace,
	public val scale: Float = 1f,
) {
	init {
		require(scale.isFinite() && scale > 0f)
	}

	internal val hairline = 1.dp * scale
	internal val searchScrim = background.copy(alpha = 0.85f)
	internal val searchSurface = foreground.copy(alpha = 0.102f).compositeOver(background)
	internal val searchBorder = foreground.copy(alpha = 0.14f)
	internal val searchMinimum = 420.dp * scale
	internal val outline = 2.dp * scale
	internal val border = 3.dp * scale
	internal val gap = 4.dp * scale
	internal val small = 8.dp * scale
	internal val medium = 12.dp * scale
	internal val rowPadding = 10.dp * scale
	internal val disabledAlpha = 0.35f
	internal val sidebarLabel = text(14).copy(lineHeight = (26 * scale).sp)
	internal val inset = 16.dp * scale
	internal val icon = 24.dp * scale
	internal val panel = 28.dp * scale
	internal val edge = 32.dp * scale
	internal val play = 40.dp * scale
	internal val row = 44.dp * scale
	internal val button = 48.dp * scale
	internal val transport = 52.dp * scale
	internal val skipBottom = 88.dp * scale
	internal val volumeInset = 64.dp * scale
	internal val seekInset = 132.dp * scale
	internal val volume = 140.dp * scale
	internal val menu = 250.dp * scale
	internal val frame = 280.dp * scale
	internal val episodeImage = 180.dp * scale
	internal val aspect = 16f / 9f
	internal val selectedScale = 1.1f
	internal val clear = Color.Transparent
	internal val selection = foreground.copy(alpha = 0.12f)
	internal val highlight = foreground.copy(alpha = 0.06f)
	internal val outlineColor = focus.copy(alpha = 0.85f)
	internal val ring = focus.copy(alpha = 0.9f)
	internal val volumeBackground = background.copy(alpha = 0.75f)
	internal val noticeBackground = background.copy(alpha = 0.7f)
	internal val overlay = background.copy(alpha = 0.9f)
	internal val chapter = foreground.copy(alpha = 0.3f)
	internal val buffered = foreground.copy(alpha = 0.08f)
	internal val panelGradient = Brush.horizontalGradient(listOf(background.copy(alpha = 0.88f), Color.Transparent))
	internal val sidebar = 320.dp * scale
	internal val searchWidth = 640.dp * scale
	internal val scrim = background.copy(alpha = 0.8f)
	internal val topGradient = Brush.verticalGradient(listOf(scrim, clear))
	internal val bottomGradient = Brush.verticalGradient(listOf(clear, overlay))
	internal val dim = foreground.copy(alpha = 0.7f)
	internal val secondary = foreground.copy(alpha = 0.8f)
	internal val track = foreground.copy(alpha = 0.827f).compositeOver(background).copy(alpha = 0.4f)

	internal fun text(
		size: Int,
		color: Color = foreground,
		family: FontFamily = font,
	): TextStyle = TextStyle(color = color, fontSize = (size * scale).sp, fontFamily = family)

	internal val selectedTime = text(16, foreground.copy(alpha = 0.95f))
	internal val previewTime = text(16, foreground.copy(alpha = 0.55f))
	internal val title = text(18).copy(fontWeight = FontWeight.Medium)
	internal val subtitle = text(14, secondary)
	internal val clock = text(14, family = clockFont)
	internal val label = text(15)
	internal val message = text(16)
	internal val heading = text(20)
	internal val large = text(22).copy(fontWeight = FontWeight.Bold)
	internal val show = text(28)
}
