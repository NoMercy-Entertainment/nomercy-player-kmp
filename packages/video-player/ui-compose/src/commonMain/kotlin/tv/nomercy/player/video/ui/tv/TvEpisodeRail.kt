// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import tv.nomercy.player.core.format.formatSeconds
import tv.nomercy.player.video.tv.TvChromeItem
import tv.nomercy.player.video.tv.TvEpisode
import tv.nomercy.player.video.ui.chrome.LocalChromeSlots
import tv.nomercy.player.video.ui.chrome.menus.episodeToken
import tv.nomercy.player.video.ui.chrome.menus.seasonLabel
import tv.nomercy.player.video.ui.chrome.rememberMenuStrings

@Composable
internal fun EpisodeRail(
	episodes: List<TvEpisode>,
	onSelect: (String) -> Unit,
	modifier: Modifier,
) {
	val theme = tvTheme
	val queue = LocalTvFeedback.current.queue
	val rail = remember(episodes, queue) { EpisodeRailState(episodes, queue) }
	Row(
		modifier
			.fillMaxSize()
			.background(theme.overlay)
			.padding(horizontal = theme.edge)
			.testTag(EPISODES_TAG),
		horizontalArrangement = Arrangement.spacedBy(theme.edge),
	) {
		if (rail.seasons.isNotEmpty()) SeasonList(rail, Modifier.weight(1f))
		EpisodeList(rail, onSelect, Modifier.weight(2f))
	}
}

private class EpisodeRailState(
	val episodes: List<TvEpisode>,
	queue: List<TvChromeItem>,
) {
	val metadata = queue.associateBy { it.id }
	val seasons = episodes.mapNotNull { metadata[it.id]?.season }.distinct()
	val seasonFocus = seasons.associateWith { FocusRequester() }
	val targets = episodes.map { FocusRequester() }
	var selected by mutableIntStateOf(episodes.indexOfFirst { it.isCurrent }.coerceAtLeast(0))
	var jump by mutableStateOf<Int?>(selected.takeIf { episodes.isNotEmpty() })
	val season: Int? get() = metadata[episodes.getOrNull(selected)?.id]?.season

	fun choose(number: Int) {
		val index = episodes.indexOfFirst { metadata[it.id]?.season == number }
		if (index >= 0) jump = index
	}
}

@Composable
private fun SeasonList(
	rail: EpisodeRailState,
	modifier: Modifier,
) {
	val strings = rememberMenuStrings()
	val list = rememberLazyListState()
	LaunchedEffect(rail.season) {
		val index = rail.seasons.indexOf(rail.season)
		if (index >= 0 && list.layoutInfo.visibleItemsInfo.none { it.index == index }) list.scrollToItem(index)
	}
	LazyColumn(
		modifier.fillMaxHeight(),
		state = list,
		contentPadding = PaddingValues(vertical = tvTheme.edge),
		verticalArrangement = Arrangement.spacedBy(tvTheme.small, Alignment.CenterVertically),
	) {
		items(rail.seasons, key = { it }) { number ->
			TvMenuItem(
				seasonLabel(strings, number),
				{ rail.choose(number) },
				Modifier.focusProperties { right = rail.targets[rail.selected] },
				isCurrent = rail.season == number,
				focusRequester = rail.seasonFocus[number],
			)
		}
	}
}

@Composable
private fun EpisodeList(
	rail: EpisodeRailState,
	onSelect: (String) -> Unit,
	modifier: Modifier,
) {
	val list = rememberLazyListState(initialFirstVisibleItemIndex = rail.selected)
	LaunchedEffect(rail, rail.jump) {
		rail.jump?.let { target ->
			list.scrollToItem(target)
			withFrameNanos {}
			rail.targets[target].requestFocus()
			rail.jump = null
		}
	}
	LazyColumn(
		modifier,
		state = list,
		contentPadding = PaddingValues(vertical = tvTheme.transport),
		verticalArrangement = Arrangement.spacedBy(tvTheme.small),
	) {
		itemsIndexed(rail.episodes, key = { _, episode -> episode.id }) { index, episode ->
			val item = rail.metadata[episode.id]
			val target = rail.seasonFocus[item?.season]
			val row = TvRowLabel(episode.title, episode.subtitle ?: item?.description, episode.isCurrent)
			TvChoice(
				row,
				{ onSelect(episode.id) },
				Modifier
					.focusRequester(rail.targets[index])
					.focusProperties { left = target ?: FocusRequester.Default }
					.onFocusChanged { if (it.isFocused) rail.selected = index },
			) {
				if (item != null) EpisodePreview(item, index)
			}
		}
	}
}

@Composable
private fun EpisodePreview(
	item: TvChromeItem,
	index: Int,
) {
	val theme = tvTheme
	val artwork = LocalChromeSlots.current.artwork
	val image = item.image?.takeIf { it.isNotBlank() && artwork != null }
	val frame = if (image == null) Modifier else Modifier.aspectRatio(theme.aspect)
	val token = episodeToken(rememberMenuStrings(), item, index)
	Box(
		Modifier
			.padding(end = theme.small)
			.width(theme.episodeImage)
			.then(frame)
			.clip(RoundedCornerShape(theme.small))
			.background(theme.scrim),
		contentAlignment = Alignment.BottomCenter,
	) {
		image?.let { artwork?.invoke(it, Modifier.fillMaxSize()) }
		Row(
			Modifier.fillMaxWidth().background(theme.scrim).padding(theme.small),
			horizontalArrangement = Arrangement.SpaceBetween,
		) {
			BasicText(token, style = theme.subtitle)
			item.durationSeconds?.let { BasicText(formatSeconds(it), style = theme.subtitle) }
		}
		item.progressPercent?.let { percent ->
			val fraction = percent.coerceIn(0, FULL) / FULL.toFloat()
			val progress = Modifier.align(Alignment.BottomStart).fillMaxWidth(fraction).height(theme.gap)
			Box(progress.background(theme.foreground))
		}
	}
}

private const val FULL = 100
