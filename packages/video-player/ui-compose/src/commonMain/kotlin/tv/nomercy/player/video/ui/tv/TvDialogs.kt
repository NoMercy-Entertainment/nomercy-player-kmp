// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import tv.nomercy.player.video.tv.TvEpisode
import tv.nomercy.player.video.tv.TvTrack

@Composable
public fun TvEpisodesDialog(
	episodes: List<TvEpisode>,
	onSelect: (String) -> Unit,
	title: String,
	modifier: Modifier = Modifier,
) {
	EpisodeRail(episodes, onSelect, modifier.semantics { paneTitle = title })
}

@Composable
public fun TvTrackDialog(
	tracks: List<TvTrack>,
	onSelect: (String) -> Unit,
	title: String,
	tag: String,
	modifier: Modifier = Modifier,
	extraRow: (@Composable () -> Unit)? = null,
) {
	val theme = tvTheme
	val column = TrackList(title, tracks, wrap = extraRow == null)
	val panel = modifier.fillMaxSize().background(theme.scrim).padding(theme.edge)
	Box(panel.testTag(tag), Alignment.Center) {
		TrackColumn(column, onSelect, Modifier.padding(theme.inset), extraRow)
	}
}

// The subtitle list plus a search row. With no tracks that row is the only
// thing a remote can press, so it takes focus.
@Composable
internal fun TvSubtitleDialog(
	tracks: List<TvTrack>,
	strings: TvChromeStrings,
	onSelect: (String) -> Unit,
	onSearchOnline: () -> Unit,
	modifier: Modifier = Modifier,
) {
	val screens = LocalTvScreens.current
	val scene = LocalTvScene.current
	val showSearch =
		scene == null || screens.available(TvPart.SUBTITLE_SEARCH, scene.content, scene.controller.hasSearch)
	val searchFocus = remember { FocusRequester() }
	LaunchedEffect(tracks.isEmpty(), showSearch) {
		if (tracks.isEmpty() && showSearch) searchFocus.requestFocus()
	}

	TvTrackDialog(
		tracks = tracks,
		onSelect = onSelect,
		title = strings.subtitles,
		tag = SUBTITLE_TAG,
		modifier = modifier,
		extraRow = {
			if (showSearch) {
				TvMenuItem(strings.searchSubtitles, onSearchOnline, focusRequester = searchFocus)
			}
		},
	)
}

internal const val EPISODES_TAG = "tv-episodes-dialog"
internal const val AUDIO_TAG = "tv-audio-dialog"
internal const val SUBTITLE_TAG = "tv-subtitle-dialog"
