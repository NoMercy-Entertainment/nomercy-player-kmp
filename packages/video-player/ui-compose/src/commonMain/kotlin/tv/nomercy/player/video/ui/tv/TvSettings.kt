// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import tv.nomercy.player.core.events.SubtitleStyle
import tv.nomercy.player.ui.FluentIcons
import tv.nomercy.player.video.tv.TvChromeController
import tv.nomercy.player.video.tv.TvDialog
import tv.nomercy.player.video.tv.TvTrack
import tv.nomercy.player.video.ui.chrome.AutoSkipPreference
import tv.nomercy.player.video.ui.chrome.ChromeCommands
import tv.nomercy.player.video.ui.chrome.ChromeState
import tv.nomercy.player.video.ui.chrome.menus.ASPECT_RATIOS
import tv.nomercy.player.video.ui.chrome.menus.MenuStrings
import tv.nomercy.player.video.ui.chrome.menus.SubtitleSetting
import tv.nomercy.player.video.ui.chrome.menus.aspectLabel
import tv.nomercy.player.video.ui.chrome.menus.qualityLabel
import tv.nomercy.player.video.ui.chrome.menus.subtitleSettingLabel
import tv.nomercy.player.video.ui.chrome.rememberMenuStrings

@Composable
internal fun SettingsPanel(
	scene: TvScene,
	modifier: Modifier,
) {
	val state = LocalTvFeedback.current
	val commands = LocalTvCommands.current
	val strings = rememberMenuStrings()
	val options = LocalTvScreens.current
	val path = remember(scene.controller) { SettingsPath(scene.controller) }
	val model = SettingsModel(scene, strings, state, commands, path)
	val page = model.page(options, LocalTvAutoSkip.current)
	var inside by remember { mutableStateOf(false) }
	val theme = tvTheme
	val gradient = theme.panelGradient
	Box(
		modifier.fillMaxSize().background(gradient).onPreviewKeyEvent(path::onKey),
		Alignment.CenterStart,
	) {
		val panel = Modifier.onFocusChanged { inside = it.hasFocus }.focusGroup()
		Column(panel.fillMaxHeight().width(theme.sidebar).padding(theme.medium)) {
			Row(verticalAlignment = Alignment.CenterVertically) {
				TvIconButton(FluentIcons.Back, scene.strings.back, path::back)
				BasicText(page.title, style = theme.subtitle)
			}
			key(path.pane, path.property) {
				SettingsRows(page, inside, Modifier.padding(theme.small))
			}
		}
	}
}

@Composable
private fun SettingsRows(
	page: SettingsPage,
	inside: Boolean,
	modifier: Modifier,
) {
	val focus = remember { FocusRequester() }
	val controller = LocalTvScene.current?.controller
	val index = page.focusIndex
	val list = rememberLazyListState(initialFirstVisibleItemIndex = index.coerceAtLeast(0))
	var entered by remember { mutableStateOf(false) }
	LaunchedEffect(inside, index) {
		val needsFocus = !inside || !entered
		val available = index >= 0 && controller?.ui?.value?.dialog == TvDialog.Settings
		if (available && needsFocus) {
			list.scrollToItem(index)
			withFrameNanos {}
			entered = focus.requestFocus()
		}
	}
	LazyColumn(modifier, state = list, verticalArrangement = Arrangement.spacedBy(tvTheme.gap)) {
		itemsIndexed(page.rows) { position, row ->
			val target = if (position == index) Modifier.focusRequester(focus) else Modifier
			val label = TvRowLabel(row.label, row.value, position == page.selected, row)
			TvChoice(label, row.activate, target)
		}
	}
}

private enum class Pane { Main, Audio, Subtitle, Style, Quality, Aspect }

private class SettingsPath(
	private val controller: TvChromeController,
) {
	var pane by mutableStateOf(Pane.Main)
	var property by mutableStateOf<SubtitleSetting?>(null)

	fun onKey(event: KeyEvent): Boolean {
		if (event.type != KeyEventType.KeyDown) return false
		if (event.key != Key.Back && event.key != Key.Escape) return false
		back()
		return true
	}

	fun back() {
		when {
			property != null -> property = null
			pane != Pane.Main -> pane = Pane.Main
			else -> controller.onBack()
		}
	}
}

private class SettingsPage(
	val title: String,
	val rows: List<TvSetting>,
	val selected: Int = -1,
) {
	val focusIndex = selected.takeIf { rows.getOrNull(it)?.enabled == true } ?: rows.indexOfFirst { it.enabled }
}

private class SettingsModel(
	private val scene: TvScene,
	private val strings: MenuStrings,
	private val state: ChromeState,
	private val commands: ChromeCommands?,
	private val path: SettingsPath,
) {
	private val controller = scene.controller
	private val audio = scene.content.audioTracks
	private val subtitles = subtitleChoices(scene)

	fun page(
		options: TvScreens,
		skip: AutoSkipPreference?,
	): SettingsPage =
		when (path.pane) {
			Pane.Main -> main(options, skip)
			Pane.Audio -> tracks(scene.strings.language, audio, controller::chooseAudioTrack)
			Pane.Subtitle -> tracks(strings.subtitles, subtitles, controller::chooseSubtitleTrack)
			Pane.Style -> path.property?.let { choices(it) } ?: style()
			Pane.Quality -> quality()
			Pane.Aspect -> aspect()
		}

	private fun main(
		options: TvScreens,
		skip: AutoSkipPreference?,
	): SettingsPage {
		val rows =
			buildList {
				if (TvPart.LANGUAGES in options.order) {
					add(TvSetting(scene.strings.language, current(audio), audio.size > 1) { path.pane = Pane.Audio })
				}
				if (TvPart.SUBTITLES in options.order) {
					val enabled = subtitles.isNotEmpty()
					add(TvSetting(scene.strings.subtitles, current(subtitles), enabled) { path.pane = Pane.Subtitle })
				}
				if (commands != null) {
					add(TvSetting(strings.subtitleSettings, null) { path.pane = Pane.Style })
					val label = state.activeQuality?.let(::qualityLabel) ?: strings.automatic
					add(TvSetting(strings.quality, label, state.qualityLevels.size > 1) { path.pane = Pane.Quality })
					val aspect = aspectLabel(state.aspectRatio, strings)
					add(TvSetting(strings.aspectRatio, aspect) { path.pane = Pane.Aspect })
				}
				if (skip != null) add(skipSetting(skip, strings))
				addAll(options.settings)
				add(
					TvSetting(scene.strings.restart, null) {
						controller.onBack()
						controller.restart()
					},
				)
			}
		return SettingsPage(scene.strings.settings, rows)
	}

	private fun current(tracks: List<TvTrack>): String? = tracks.firstOrNull { it.isCurrent }?.label

	private fun tracks(
		title: String,
		tracks: List<TvTrack>,
		select: (String) -> Unit,
	): SettingsPage {
		val rows =
			tracks.map { track ->
				TvSetting(track.label, null) {
					select(track.id)
					path.back()
				}
			}
		return SettingsPage(title, rows, tracks.indexOfFirst { it.isCurrent })
	}

	private fun quality(): SettingsPage {
		val levels = listOf(null) + state.qualityLevels
		val rows =
			levels.map { level ->
				TvSetting(level?.let(::qualityLabel) ?: strings.automatic, null) {
					commands?.selectQuality(level)
					path.back()
				}
			}
		return SettingsPage(strings.quality, rows, if (state.qualityAuto) 0 else levels.indexOf(state.activeQuality))
	}

	private fun aspect(): SettingsPage {
		val modes = ASPECT_RATIOS
		val rows =
			modes.map { mode ->
				TvSetting(aspectLabel(mode, strings), null) {
					commands?.setAspectRatio(mode)
					path.back()
				}
			}
		return SettingsPage(strings.aspectRatio, rows, modes.indexOf(state.aspectRatio))
	}

	private fun style(): SettingsPage {
		val properties =
			SubtitleSetting.entries.map { setting ->
				TvSetting(strings.subtitleSettingLabel(setting), setting.valueOf(state.subtitleStyle)) {
					path.property = setting
				}
			}
		val reset = TvSetting(strings.reset, null) { commands?.setSubtitleStyle(SubtitleStyle()) }
		return SettingsPage(strings.subtitleSettings, properties + reset)
	}

	private fun choices(setting: SubtitleSetting): SettingsPage {
		val choices = setting.choices()
		val rows =
			choices.map { choice ->
				TvSetting(choice, null) { commands?.setSubtitleStyle(setting.applied(state.subtitleStyle, choice)) }
			}
		val selected = choices.indexOfFirst { setting.applied(state.subtitleStyle, it) == state.subtitleStyle }
		return SettingsPage(strings.subtitleSettingLabel(setting), rows, selected)
	}
}

internal fun skipSetting(
	skip: AutoSkipPreference,
	strings: MenuStrings,
): TvSetting =
	TvSetting(strings.autoSkipChapters, if (skip.enabled) strings.on else strings.off) {
		skip.onChange(!skip.enabled)
	}
