// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.tv

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import tv.nomercy.player.video.tv.TvChromeUi
import tv.nomercy.player.video.tv.TvDialog
import tv.nomercy.player.video.ui.chrome.ChromeState
import tv.nomercy.player.video.ui.chrome.SKIP_INTRO_TAG
import tv.nomercy.player.video.ui.chrome.SKIP_OUTRO_TAG
import tv.nomercy.player.video.ui.chrome.SkipKind
import tv.nomercy.player.video.ui.chrome.SkipPill
import tv.nomercy.player.video.ui.chrome.skipOffer
import tv.nomercy.player.video.ui.chrome.skipTargetOf

internal val LocalTvSkip = compositionLocalOf<TvSkip?> { null }

internal class TvSkipAction(
	val label: String,
	val tag: String,
	val select: () -> Unit,
)

internal class TvSkip(
	val actions: List<TvSkipAction>,
	val intro: Boolean,
	val controls: Boolean,
) {
	val buttons = actions.map { FocusRequester() }
	val top = FocusRequester()
	val bottom = FocusRequester()

	fun navigate(
		event: KeyEvent,
		index: Int,
	): Boolean {
		val target =
			when (event.key) {
				Key.DirectionLeft -> buttons.getOrNull(index - 1)
				Key.DirectionRight -> buttons.getOrNull(index + 1)
				Key.DirectionUp -> top.takeIf { controls }
				Key.DirectionDown -> bottom.takeIf { controls }
				else -> return false
			}
		if (event.type == KeyEventType.KeyDown) target?.requestFocus()
		return target != null || event.key == Key.DirectionLeft || event.key == Key.DirectionRight
	}
}

@Composable
internal fun rememberTvSkip(
	scene: TvScene,
	state: ChromeState,
	ui: TvChromeUi,
): TvSkip? {
	val screens = LocalTvScreens.current
	val automatic = LocalTvAutoSkip.current?.enabled ?: state.autoSkipChapters
	val suppressed = automatic || state.error != null
	if (suppressed || !screens.showsPrompts(ui)) return null
	val kind = skipOffer(state) ?: return null
	val target = skipTargetOf(state)
	val bars = ui.controlsVisible && screens.hasStandardBars(state)
	return remember(scene.controller, scene.strings, kind, target, state.hasNext, bars) {
		val actions = skipActions(scene, kind, target, state.hasNext)
		if (actions.isEmpty()) null else TvSkip(actions, kind == SkipKind.Intro, bars)
	}
}

private fun TvScreens.showsPrompts(ui: TvChromeUi): Boolean {
	val watching = ui.dialog == TvDialog.None && !ui.preScreenVisible
	val builtIn = TvPart.CENTER_OVERLAY in order && TvPart.CENTER_OVERLAY !in parts
	return watching && builtIn && !ui.seekMode
}

private fun TvScreens.hasStandardBars(state: ChromeState): Boolean {
	val bars = listOf(TvPart.TOP_BAR, TvPart.BOTTOM_BAR)
	val hasTopAction = TvPart.SETTINGS in order || state.hasNext
	return hasTopAction && bars.all { it in order && it !in parts }
}

private fun skipActions(
	scene: TvScene,
	kind: SkipKind,
	target: Double?,
	hasNext: Boolean,
): List<TvSkipAction> =
	buildList {
		val callbacks = scene.controller.callbacks
		val strings = scene.strings
		if (target != null) {
			val intro = kind == SkipKind.Intro
			val label = if (intro) strings.skipIntro else strings.skipOutro
			val tag = if (intro) SKIP_INTRO_TAG else SKIP_OUTRO_TAG
			add(TvSkipAction(label, tag) { callbacks.seek(target.toFloat()) })
		}
		if (kind == SkipKind.Outro && hasNext) {
			add(TvSkipAction(strings.next, "tv-skip-next", callbacks::next))
		}
	}

@Composable
internal fun topSkipLink(first: Boolean = true): Modifier {
	val skip = LocalTvSkip.current ?: return Modifier
	val link = Modifier.focusProperties { down = skip.buttons.first() }
	return if (first) link.focusRequester(skip.top) else link
}

@Composable
internal fun bottomSkipLink(): Modifier {
	val skip = LocalTvSkip.current ?: return Modifier
	return Modifier.focusRequester(skip.bottom).focusProperties { up = skip.buttons.first() }
}

@Composable
internal fun TvSkipLayer(modifier: Modifier) {
	val skip = LocalTvSkip.current ?: return
	val theme = tvTheme
	val alignment = if (skip.intro) Alignment.BottomStart else Alignment.BottomEnd
	val recovery = LocalTvRecovery.current
	DisposableEffect(skip, recovery) {
		recovery?.prompt = skip.buttons.first()
		onDispose { recovery?.prompt = null }
	}
	LaunchedEffect(skip) {
		if (!skip.controls) skip.buttons.first().requestFocus()
	}
	Box(modifier.fillMaxSize().padding(horizontal = theme.transport).padding(bottom = theme.skipBottom), alignment) {
		Row(horizontalArrangement = Arrangement.spacedBy(theme.medium)) {
			skip.actions.forEachIndexed { index, action ->
				val target = Modifier.focusRequester(skip.buttons[index]).onPreviewKeyEvent { skip.navigate(it, index) }
				SkipPill(action.label, action.select, action.tag, target)
			}
		}
	}
}
