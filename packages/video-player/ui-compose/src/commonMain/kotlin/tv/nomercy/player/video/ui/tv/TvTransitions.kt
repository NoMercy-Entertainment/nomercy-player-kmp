// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.tv

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import tv.nomercy.player.video.tv.TvChromeUi
import tv.nomercy.player.video.tv.TvDialog

@Composable
internal fun TvPicture(
	scene: TvScene,
	ui: TvChromeUi,
	surface: @Composable () -> Unit,
	layers: @Composable () -> Unit,
) {
	val screens = LocalTvScreens.current
	val theme = screens.theme
	val settings = ui.dialog == TvDialog.Settings && screens.usesDefault(TvPart.SETTINGS)
	val shrink by animateFloatAsState(if (settings) 1f else 0f, tween(SETTINGS_MS))
	var titleHeight by remember { mutableIntStateOf(0) }
	Box(Modifier.fillMaxSize()) {
		Box(Modifier.fillMaxSize().graphicsLayer { fitPicture(theme, shrink, titleHeight) }) {
			surface()
		}
		layers()
		if (shrink > 0f && screens.usesDefault(TvPart.TOP_BAR)) {
			TitleBlock(
				scene.content.item,
				scene.strings,
				Modifier
					.align(Alignment.TopEnd)
					.tvSafeArea()
					.fillMaxWidth(TITLE_WIDTH)
					.graphicsLayer { alpha = shrink }
					.onSizeChanged { titleHeight = it.height }
					.padding(vertical = theme.edge)
					.padding(end = theme.play),
			)
		}
	}
}

private fun TvScreens.usesDefault(name: String): Boolean = name in order && name !in parts

private fun GraphicsLayerScope.fitPicture(
	theme: TvTheme,
	fraction: Float,
	titleHeight: Int,
) {
	if (size.width <= 0f) return
	val left = (theme.sidebar + theme.icon).toPx()
	val right = theme.button.toPx()
	val target = ((size.width - left - right) / size.width).coerceIn(MIN_SCALE, 1f)
	scaleX = 1f - fraction * (1f - target)
	scaleY = scaleX
	translationX = fraction * (left - right) / 2f
	translationY = fraction * titleHeight / 2f
	clip = fraction > 0f
	shape = RoundedCornerShape(theme.inset * fraction)
}

@Composable
internal fun TvTransition(
	name: String,
	visible: Boolean,
	content: @Composable () -> Unit,
) {
	if (name !in TvPart.defaults || name == TvPart.CENTER_OVERLAY) {
		if (visible) content()
		return
	}
	val below = name == TvPart.BOTTOM_BAR || name == TvPart.SEEK_STRIP
	val alignment = if (below) Alignment.BottomCenter else Alignment.TopCenter
	Box(Modifier.fillMaxSize(), contentAlignment = alignment) {
		AnimatedVisibility(
			visible = visible,
			enter = enter(name),
			exit = exit(name),
		) {
			content()
		}
	}
}

private fun enter(name: String): EnterTransition =
	when (name) {
		TvPart.TOP_BAR, TvPart.MESSAGE -> slideInVertically { -it } + fadeIn()
		TvPart.BOTTOM_BAR, TvPart.SEEK_STRIP -> slideInVertically { it } + fadeIn()
		TvPart.SETTINGS -> slideInHorizontally(tween(SETTINGS_MS)) { -it } + fadeIn(tween(SETTINGS_MS))
		else -> fadeIn()
	}

private fun exit(name: String): ExitTransition =
	when (name) {
		TvPart.TOP_BAR, TvPart.MESSAGE -> slideOutVertically { -it } + fadeOut()
		TvPart.BOTTOM_BAR, TvPart.SEEK_STRIP -> slideOutVertically { it } + fadeOut()
		TvPart.SETTINGS -> slideOutHorizontally(tween(SETTINGS_MS)) { -it } + fadeOut(tween(SETTINGS_MS))
		else -> fadeOut()
	}

private const val SETTINGS_MS = 400
private const val MIN_SCALE = 0.5f
