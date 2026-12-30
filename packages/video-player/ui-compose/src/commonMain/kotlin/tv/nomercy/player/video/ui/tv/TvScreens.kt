// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.tv

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import tv.nomercy.player.video.tv.TvChromeContent
import tv.nomercy.player.video.tv.TvTrack
import tv.nomercy.player.video.ui.chrome.AutoSkipPreference
import tv.nomercy.player.video.ui.chrome.ChromeCommands
import tv.nomercy.player.video.ui.chrome.ChromeState

public object TvPart {
	public const val TOP_BAR: String = "topBar"
	public const val BOTTOM_BAR: String = "bottomBar"
	public const val CHAPTER_PROGRESS: String = "chapterProgress"
	public const val SEEK_STRIP: String = "seekStrip"
	public const val CENTER_OVERLAY: String = "centerOverlay"
	public const val VOLUME: String = "volume"
	public const val MESSAGE: String = "message"
	public const val ERROR: String = "error"
	public const val START: String = "start"
	public const val EPISODES: String = "episodes"
	public const val LANGUAGES: String = "languages"
	public const val SUBTITLES: String = "subtitles"
	public const val SUBTITLE_SEARCH: String = "subtitleSearch"
	public const val SETTINGS: String = "settings"

	public val defaults: List<String> =
		listOf(
			TOP_BAR,
			BOTTOM_BAR,
			CHAPTER_PROGRESS,
			SEEK_STRIP,
			CENTER_OVERLAY,
			MESSAGE,
			START,
			EPISODES,
			LANGUAGES,
			SUBTITLES,
			SUBTITLE_SEARCH,
			SETTINGS,
			VOLUME,
			ERROR,
		)
}

public class TvSearch(
	public val request: () -> Unit,
	public val results: List<TvTrack>,
	public val select: (String) -> Unit,
	public val status: String? = null,
)

public class TvSetting(
	public val label: String,
	public val value: String?,
	public val enabled: Boolean,
	public val activate: () -> Unit,
) {
	public constructor(
		label: String,
		value: String?,
		activate: () -> Unit,
	) : this(label, value, true, activate)
}

public class TvScreens(
	order: List<String> = TvPart.defaults,
	public val parts: Map<String, @Composable (Modifier) -> Unit> = emptyMap(),
	public val theme: TvTheme = TvTheme(),
	public val search: TvSearch? = null,
	public val settings: List<TvSetting> = emptyList(),
	public val feedback: ChromeState? = null,
) {
	public val order: List<String> = order.distinct().filter { it in TvPart.defaults || it in parts }

	internal fun available(
		name: String,
		content: TvChromeContent,
		hostSearch: Boolean = false,
	): Boolean {
		if (name !in order) return false
		if (name in parts) return true
		return when (name) {
			TvPart.EPISODES -> content.episodes.size > 1
			TvPart.LANGUAGES -> content.audioTracks.size > 1
			TvPart.SUBTITLES -> content.subtitleTracks.isNotEmpty() || available(TvPart.SUBTITLE_SEARCH, content, hostSearch)
			TvPart.SUBTITLE_SEARCH -> search != null || hostSearch
			else -> true
		}
	}
}

public val LocalTvScreens: ProvidableCompositionLocal<TvScreens> = staticCompositionLocalOf { TvScreens() }

public val LocalTvAutoSkip: ProvidableCompositionLocal<AutoSkipPreference?> = compositionLocalOf { null }

internal val LocalTvCommands = compositionLocalOf<ChromeCommands?> { null }

internal val LocalTvFeedback = compositionLocalOf { ChromeState() }

internal val tvTheme: TvTheme
	@Composable get() = LocalTvScreens.current.theme

@Composable
internal fun TvSlot(
	name: String,
	modifier: Modifier = Modifier,
	content: @Composable (Modifier) -> Unit,
) {
	val screens = LocalTvScreens.current
	if (name in screens.order) {
		val custom = screens.parts[name]
		if (custom == null) content(modifier) else custom(modifier.testTag(name))
	}
}
