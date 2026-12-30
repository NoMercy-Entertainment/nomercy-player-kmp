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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import tv.nomercy.player.ui.FluentIcons
import tv.nomercy.player.video.tv.TvChromeContent
import tv.nomercy.player.video.tv.TvDialog
import tv.nomercy.player.video.tv.episodeLabel
import tv.nomercy.player.video.tv.showTitle

@Composable
public fun TvPreScreen(
	content: TvChromeContent,
	strings: TvChromeStrings,
	actions: TvPreScreenActions,
	modifier: Modifier = Modifier,
) {
	val theme = tvTheme
	Row(
		modifier
			.fillMaxSize()
			.background(theme.scrim)
			.padding(theme.edge)
			.testTag(PRE_SCREEN_TAG),
		verticalAlignment = Alignment.CenterVertically,
		horizontalArrangement = Arrangement.spacedBy(theme.edge),
	) {
		Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(theme.medium)) {
			val title = showTitle(content.item, "")
			if (title.isNotBlank()) BasicText(title, style = theme.show)
			if (content.episodes.size > 1) {
				BasicText("${content.episodes.size} ${strings.episodes}", style = theme.subtitle)
			}
			val subtitle = episodeLabel(content.item)
			if (subtitle.isNotBlank()) BasicText(subtitle, style = theme.large)
			content.item?.description?.let {
				BasicText(it, style = theme.message, maxLines = 4, overflow = TextOverflow.Ellipsis)
			}
			StartActions(content, strings, actions, Modifier.width(theme.menu))
		}
	}
}

@Composable
private fun StartActions(
	content: TvChromeContent,
	strings: TvChromeStrings,
	actions: TvPreScreenActions,
	modifier: Modifier,
) {
	val resume = remember { FocusRequester() }
	val screens = LocalTvScreens.current
	val scene = LocalTvScene.current
	val standalone = scene == null
	val play = if (standalone) strings.resume else strings.play
	LaunchedEffect(resume) { resume.requestFocus() }
	Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(tvTheme.gap)) {
		StartButton(play, TvGlyph.Play.image(), actions.resume, Modifier.focusRequester(resume))
		StartButton(strings.restart, TvGlyph.Restart.image(), actions.restart)
		if (screens.available(TvPart.LANGUAGES, content)) {
			StartButton(strings.language, TvGlyph.Globe.image(), { actions.open(TvDialog.Language) })
		}
		val separate = standalone || !screens.available(TvPart.LANGUAGES, content)
		val subtitles = standalone || screens.available(TvPart.SUBTITLES, content, scene?.controller?.hasSearch == true)
		if (separate && subtitles) {
			StartButton(strings.subtitles, FluentIcons.SubtitlesHover, { actions.open(TvDialog.Subtitle) })
		}
		if (screens.available(TvPart.EPISODES, content)) {
			StartButton(strings.episodes, TvGlyph.Playlist.image(), { actions.open(TvDialog.Episodes) })
		}
	}
}

@Composable
private fun StartButton(
	label: String,
	icon: ImageVector,
	activate: () -> Unit,
	modifier: Modifier = Modifier,
) {
	val theme = tvTheme
	TvChoice(TvRowLabel(label), activate, modifier) {
		Image(
			icon,
			null,
			Modifier.padding(end = theme.small).size(theme.icon),
			colorFilter = ColorFilter.tint(theme.foreground),
		)
	}
}

public class TvPreScreenActions(
	public val resume: () -> Unit,
	public val restart: () -> Unit,
	public val open: (TvDialog) -> Unit,
)

internal const val PRE_SCREEN_TAG = "tv-pre-screen"
