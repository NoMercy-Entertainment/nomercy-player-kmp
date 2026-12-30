// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import kotlinx.coroutines.launch
import tv.nomercy.player.video.tv.TvChromeController
import tv.nomercy.player.video.tv.TvDialog
import tv.nomercy.player.video.tv.TvTrack
import tv.nomercy.player.video.ui.chrome.menus.qualityLabel
import tv.nomercy.player.video.ui.chrome.rememberMenuStrings

@Composable
internal fun TvPanel(
	name: String,
	scene: TvScene,
	modifier: Modifier,
) {
	val controller = scene.controller
	val content = scene.content
	val screens = LocalTvScreens.current
	when (name) {
		TvPart.EPISODES ->
			TvEpisodesDialog(content.episodes, controller::chooseEpisode, scene.strings.episodes, modifier)
		TvPart.LANGUAGES -> LanguagePanel(scene, modifier)
		TvPart.SUBTITLES ->
			TvSubtitleDialog(
				subtitleChoices(scene),
				scene.strings,
				controller::chooseSubtitleTrack,
				{ startSearch(screens, controller) },
				modifier,
			)
		TvPart.SUBTITLE_SEARCH -> screens.search?.let { SearchPanel(scene, it, modifier) }
		TvPart.SETTINGS -> SettingsPanel(scene, modifier)
	}
}

internal fun subtitleChoices(scene: TvScene): List<TvTrack> {
	val tracks = scene.content.subtitleTracks
	if (tracks.isEmpty()) return emptyList()
	val off = TvTrack("", scene.strings.offValue, isCurrent = tracks.none { it.isCurrent })
	return listOf(off) + tracks.filter { it.id.isNotEmpty() }
}

private fun startSearch(
	screens: TvScreens,
	controller: TvChromeController,
) {
	screens.search?.request?.invoke() ?: controller.searchSubtitlesOnline()
	if (screens.search != null || TvPart.SUBTITLE_SEARCH in screens.parts) {
		controller.openDialog(TvDialog.SubtitleSearch)
	}
}

@Composable
private fun LanguagePanel(
	scene: TvScene,
	modifier: Modifier,
) {
	val theme = tvTheme
	val screens = LocalTvScreens.current
	val controller = scene.controller
	Row(
		modifier.fillMaxSize().background(theme.scrim).padding(horizontal = theme.play, vertical = theme.edge),
		horizontalArrangement = Arrangement.spacedBy(theme.icon),
	) {
		QualityColumn(Modifier.weight(1f))
		TrackColumn(
			TrackList(scene.strings.language, scene.content.audioTracks),
			controller::chooseAudioTrack,
			Modifier.weight(1f).testTag(AUDIO_TAG),
		)
		if (screens.available(TvPart.SUBTITLES, scene.content, controller.hasSearch)) {
			TvSlot(TvPart.SUBTITLES, Modifier.weight(1f)) { slot ->
				val tracks = subtitleChoices(scene)
				val column = TrackList(scene.strings.subtitles, tracks, initialFocus = false)
				TrackColumn(column, controller::chooseSubtitleTrack, slot.testTag(SUBTITLE_TAG)) {
					if (screens.available(TvPart.SUBTITLE_SEARCH, scene.content, controller.hasSearch)) {
						TvMenuItem(scene.strings.searchSubtitles, { startSearch(screens, controller) })
					}
				}
			}
		}
		LocalTvAutoSkip.current?.let { skip ->
			val strings = rememberMenuStrings()
			val row = skipSetting(skip, strings)
			TvMenuItem(row.label, row.activate, Modifier.weight(1f), isCurrent = skip.enabled)
		}
	}
}

@Composable
private fun QualityColumn(modifier: Modifier) {
	val state = LocalTvFeedback.current
	val commands = LocalTvCommands.current ?: return
	if (state.qualityLevels.size <= 1) return
	val strings = rememberMenuStrings()
	val levels = listOf(null) + state.qualityLevels
	val choices =
		levels.mapIndexed { index, level ->
			val label = level?.let(::qualityLabel) ?: strings.automatic
			val current = if (state.qualityAuto) level == null else level == state.activeQuality
			TvTrack(index.toString(), label, isCurrent = current)
		}
	val column = TrackList(strings.quality, choices, initialFocus = false)
	TrackColumn(column, { commands.selectQuality(levels[it.toInt()]) }, modifier)
}

internal class TrackList(
	val title: String,
	val tracks: List<TvTrack>,
	val initialFocus: Boolean = true,
	val wrap: Boolean = false,
)

@Composable
internal fun TrackColumn(
	column: TrackList,
	select: (String) -> Unit,
	modifier: Modifier,
	footer: (@Composable () -> Unit)? = null,
) {
	val tracks = column.tracks
	val targets = remember(tracks) { tracks.map { FocusRequester() } }
	val current = tracks.indexOfFirst { it.isCurrent }.coerceAtLeast(0)
	val list = rememberLazyListState(initialFirstVisibleItemIndex = current)
	val scope = rememberCoroutineScope()
	val move: (Int) -> Unit = { index -> scope.launch { list.focusTrack(index, targets) } }
	Column(modifier, verticalArrangement = Arrangement.spacedBy(tvTheme.medium)) {
		BasicText(column.title, style = tvTheme.message)
		LazyColumn(state = list, verticalArrangement = Arrangement.spacedBy(tvTheme.small)) {
			itemsIndexed(tracks, key = { _, track -> track.id }) { index, track ->
				TvMenuItem(
					track.label,
					{ select(track.id) },
					modifier = if (column.wrap) trackTabs(index, tracks.size, move) else Modifier,
					isCurrent = track.isCurrent,
					focusRequester = targets[index],
				)
			}
			if (footer != null && tracks.isNotEmpty()) item { footer() }
		}
		if (tracks.isEmpty()) footer?.invoke()
	}
	if (column.initialFocus && tracks.isNotEmpty()) {
		LaunchedEffect(current) {
			list.focusTrack(current, targets)
		}
	}
}

private fun trackTabs(
	index: Int,
	count: Int,
	move: (Int) -> Unit,
): Modifier =
	Modifier.onPreviewKeyEvent { event ->
		val tab = event.key == Key.Tab && event.type == KeyEventType.KeyDown
		if (tab) {
			val step = if (event.isShiftPressed) -1 else 1
			move((index + step).mod(count))
		}
		tab
	}

private suspend fun LazyListState.focusTrack(
	index: Int,
	targets: List<FocusRequester>,
) {
	if (layoutInfo.visibleItemsInfo.none { it.index == index }) scrollToItem(index)
	withFrameNanos {}
	targets[index].requestFocus()
}

@Composable
private fun SearchPanel(
	scene: TvScene,
	search: TvSearch,
	modifier: Modifier,
) {
	val theme = tvTheme
	val controller = scene.controller
	val close = remember { FocusRequester() }
	val shape = RoundedCornerShape(theme.inset)
	Box(modifier.fillMaxSize().background(theme.searchScrim).padding(theme.edge), Alignment.Center) {
		Column(
			Modifier
				.widthIn(min = theme.searchMinimum, max = theme.searchWidth)
				.border(theme.hairline, theme.searchBorder, shape)
				.background(theme.searchSurface, shape)
				.padding(theme.panel),
			verticalArrangement = Arrangement.spacedBy(theme.inset),
		) {
			search.status?.let { BasicText(it, style = theme.message) }
			if (search.results.isEmpty()) {
				BasicText(scene.strings.searchSubtitles, style = theme.heading)
				LaunchedEffect(close) { close.requestFocus() }
				TvMenuItem(scene.strings.close, { controller.onBack() }, focusRequester = close)
			} else {
				TrackColumn(
					TrackList(scene.strings.searchSubtitles, search.results),
					search.select,
					Modifier.fillMaxWidth(),
				)
			}
		}
	}
}
