// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.tv

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.platform.testTag
import tv.nomercy.player.ui.FluentIcons
import tv.nomercy.player.video.NMVideoPlayer
import tv.nomercy.player.video.tv.TvChromeUi
import tv.nomercy.player.video.tv.TvDialog
import tv.nomercy.player.video.ui.chrome.AutoSkipPreference
import tv.nomercy.player.video.ui.chrome.ChromeCommands
import tv.nomercy.player.video.ui.chrome.ChromeMessage
import tv.nomercy.player.video.ui.chrome.ChromeState
import tv.nomercy.player.video.ui.chrome.ClockPreference
import tv.nomercy.player.video.ui.chrome.ERROR_CODE_TAG
import tv.nomercy.player.video.ui.chrome.ERROR_TAG
import tv.nomercy.player.video.ui.chrome.rememberChromeMessage
import tv.nomercy.player.video.ui.chrome.rememberChromeState
import tv.nomercy.player.video.ui.chrome.rememberPlayerError
import tv.nomercy.player.video.ui.chrome.rememberVideoCommands

@Composable
internal fun tvCommands(scene: TvScene): ChromeCommands? {
	val player = scene.player
	if (player !is NMVideoPlayer) return null
	return rememberVideoCommands(player, LocalTvAutoSkip.current ?: AutoSkipPreference(), ClockPreference()) {}
}

@Composable
internal fun playerFeedback(
	scene: TvScene,
	ui: TvChromeUi,
): ChromeState {
	val player = scene.player ?: return remember { ChromeState() }
	val error = rememberPlayerError(player)
	if (player !is NMVideoPlayer) return ChromeState(error = error)
	val notice = rememberChromeMessage(player, scene.strings)
	val text = notice?.takeUnless { ui.menuReady && it.kind == ChromeMessage.Kind.Feedback }?.text
	val feedback = rememberChromeState(player, text, error)
	var previous by remember(player) { mutableStateOf(feedback.volume to feedback.muted) }
	LaunchedEffect(feedback.volume, feedback.muted) {
		val now = feedback.volume to feedback.muted
		if (previous != now) scene.controller.showVolume()
		previous = now
	}
	return feedback
}

private val TvChromeUi.menuReady: Boolean
	get() = preScreenVisible || dialog != TvDialog.None

internal fun ChromeState.waitFeedback(
	ui: TvChromeUi,
	strings: TvChromeStrings,
): ChromeState {
	val waiting = message == strings.loading || message == strings.buffering
	return when {
		ui.menuReady && waiting -> copy(message = null)
		!ui.menuReady && buffering && message == null -> copy(message = strings.buffering)
		else -> this
	}
}

@Composable
internal fun VolumeLayer(
	strings: TvChromeStrings,
	modifier: Modifier,
) {
	val theme = tvTheme
	val state = LocalTvFeedback.current
	val muted = state.muted || state.volume == 0
	val icon =
		when {
			muted -> FluentIcons.VolumeMuted
			state.volume > HIGH -> FluentIcons.VolumeHigh
			state.volume > LOW -> FluentIcons.VolumeMedium
			else -> FluentIcons.VolumeLow
		}
	Box(modifier.fillMaxSize().padding(end = theme.volumeInset), Alignment.CenterEnd) {
		Column(
			Modifier.size(theme.volume).background(theme.volumeBackground, CircleShape),
			horizontalAlignment = Alignment.CenterHorizontally,
			verticalArrangement = Arrangement.Center,
		) {
			Image(icon, null, Modifier.size(theme.button), colorFilter = ColorFilter.tint(theme.foreground))
			BasicText(
				if (muted) strings.mutedMessage else "${state.volume}%",
				Modifier.padding(top = theme.small),
				style = theme.large,
			)
		}
	}
}

@Composable
internal fun MessageLayer(modifier: Modifier) {
	val theme = tvTheme
	val text = LocalTvFeedback.current.message ?: return
	Box(modifier.fillMaxSize().padding(top = theme.button), Alignment.Center) {
		BasicText(
			text,
			Modifier
				.background(theme.noticeBackground, RoundedCornerShape(theme.small))
				.padding(horizontal = theme.inset, vertical = theme.small),
			style = theme.message,
		)
	}
}

@Composable
internal fun ErrorLayer(
	scene: TvScene,
	modifier: Modifier,
) {
	val error = LocalTvFeedback.current.error ?: return
	val theme = tvTheme
	val retry = remember { FocusRequester() }
	LaunchedEffect(error) { retry.requestFocus() }
	Box(modifier.fillMaxSize(), Alignment.Center) {
		Column(
			Modifier
				.widthIn(max = theme.searchWidth)
				.background(theme.scrim, RoundedCornerShape(theme.inset))
				.padding(theme.edge)
				.testTag(ERROR_TAG),
			verticalArrangement = Arrangement.spacedBy(theme.small),
			horizontalAlignment = Alignment.CenterHorizontally,
		) {
			Image(TvGlyph.Error.image(), null, Modifier.size(theme.volumeInset))
			BasicText(error.readable, style = theme.large)
			error.code?.let { BasicText(it, Modifier.testTag(ERROR_CODE_TAG), style = theme.subtitle) }
			Row(horizontalArrangement = Arrangement.spacedBy(theme.medium)) {
				val callbacks = scene.controller.callbacks
				TvMenuItem(scene.strings.restart, callbacks::restart, Modifier.weight(1f), focusRequester = retry)
				TvMenuItem(scene.strings.close, callbacks::exitPlayer, Modifier.weight(1f))
			}
		}
	}
}

private const val HIGH = 70
private const val LOW = 40
