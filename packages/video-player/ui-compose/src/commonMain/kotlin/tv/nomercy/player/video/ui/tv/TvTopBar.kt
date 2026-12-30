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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import tv.nomercy.player.ui.FluentIcons
import tv.nomercy.player.video.tv.TvChromeItem
import tv.nomercy.player.video.tv.TvDialog
import tv.nomercy.player.video.tv.episodeLabel
import tv.nomercy.player.video.tv.showTitle

@Composable
public fun TvTopBar(
	item: TvChromeItem?,
	strings: TvChromeStrings,
	onOpen: (TvDialog) -> Unit,
	modifier: Modifier = Modifier,
	onFocusChanged: (Boolean) -> Unit = {},
) {
	val theme = tvTheme
	val scene = LocalTvScene.current
	val screens = LocalTvScreens.current
	val gradient = theme.topGradient
	Row(
		modifier =
			modifier
				.fillMaxWidth()
				.background(gradient)
				.padding(vertical = theme.edge)
				.padding(start = theme.edge, end = theme.play)
				.testTag(TV_TOP_BAR_TAG)
				.onFocusChanged { onFocusChanged(it.hasFocus) }
				.focusGroup(),
		verticalAlignment = Alignment.CenterVertically,
	) {
		if (scene != null && TvPart.SETTINGS in screens.order) {
			TvIconButton(FluentIcons.Settings, strings.settings, { onOpen(TvDialog.Settings) }, topSkipLink())
		}
		if (scene != null && LocalTvFeedback.current.hasNext) {
			val link = topSkipLink(first = TvPart.SETTINGS !in screens.order)
			TvIconButton(FluentIcons.Next, strings.next, scene.controller.callbacks::next, link)
		}
		if (scene == null) {
			TvIconButton(FluentIcons.Playlist, strings.episodes, { onOpen(TvDialog.Episodes) })
			TvIconButton(FluentIcons.Subtitles, strings.subtitles, { onOpen(TvDialog.Subtitle) })
		}
		Spacer(Modifier.weight(1f))
		TitleBlock(item, Modifier.fillMaxWidth(TITLE_WIDTH))
	}
}

@Composable
internal fun TitleBlock(
	item: TvChromeItem?,
	modifier: Modifier,
) {
	Column(
		modifier.heightIn(min = tvTheme.button),
		verticalArrangement = Arrangement.Center,
		horizontalAlignment = Alignment.End,
	) {
		val title = showTitle(item, "")
		if (title.isNotBlank()) {
			BasicText(title, style = tvTheme.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
		}
		val subtitle = episodeLabel(item)
		if (subtitle.isNotBlank()) {
			BasicText(subtitle, style = tvTheme.subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
		}
	}
}

internal const val TV_TOP_BAR_TAG = "tv-top-bar"
internal const val TITLE_WIDTH = 0.75f
