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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import tv.nomercy.player.core.controllers.SKIP_SECONDS
import tv.nomercy.player.core.format.formatSeconds
import tv.nomercy.player.ui.FluentIcons
import tv.nomercy.player.video.tv.TvChromeCallbacks
import tv.nomercy.player.video.tv.TvTransportState
import tv.nomercy.player.video.ui.chrome.ChromeTranslations
import tv.nomercy.player.video.ui.chrome.get

@Composable
public fun TvBottomBar(
	state: TvTransportState,
	callbacks: TvChromeCallbacks,
	strings: TvChromeStrings,
	modifier: Modifier = Modifier,
	playFocusRequester: FocusRequester? = null,
) {
	val theme = tvTheme
	val gradient = theme.bottomGradient
	val order = LocalTvScreens.current.order
	val standalone = LocalTvScene.current == null
	val first = order.indexOf(TvPart.CHAPTER_PROGRESS) < order.indexOf(TvPart.BOTTOM_BAR)
	Row(
		modifier =
			modifier
				.fillMaxWidth()
				.background(gradient)
				.padding(horizontal = theme.transport, vertical = theme.edge)
				.testTag(BOTTOM_BAR_TAG),
		verticalAlignment = Alignment.CenterVertically,
		horizontalArrangement = Arrangement.SpaceBetween,
	) {
		if (first) ProgressSlot(state, Modifier.weight(1f))
		if (standalone) TvIconButton(FluentIcons.Restart, strings.restart, callbacks::restart)
		TvIconButton(
			icon = if (state.isPlaying) TvGlyph.Pause.image() else TvGlyph.Play.image(),
			description = if (state.isPlaying) strings.pause else strings.play,
			onClick = callbacks::togglePlay,
			modifier = Modifier.size(theme.play).then(playFocusRequester?.let { Modifier.focusRequester(it) } ?: Modifier),
		)
		if (standalone) TvIconButton(FluentIcons.Next, strings.next, callbacks::next)
		Spacer(Modifier.width(theme.medium))
		BasicText(formatSeconds(state.timeSeconds), Modifier.padding(horizontal = theme.inset), style = theme.clock)
		if (!first) ProgressSlot(state, Modifier.weight(1f))
		BasicText(
			formatSeconds((state.durationSeconds - state.timeSeconds).coerceAtLeast(0.0)),
			Modifier.padding(start = theme.inset),
			style = theme.clock.copy(color = theme.dim),
		)
	}
}

@Composable
internal fun ProgressSlot(
	state: TvTransportState,
	modifier: Modifier,
) {
	TvSlot(TvPart.CHAPTER_PROGRESS, modifier) { slot ->
		TvChapterProgressBar(state.timeSeconds, state.durationSeconds, state.chapters, slot)
	}
}

public fun tvChromeStrings(locale: String): TvChromeStrings = tvChromeStrings(locale, SKIP_SECONDS)

public fun tvChromeStrings(
	locale: String,
	seekStep: Double,
): TvChromeStrings {
	fun tip(name: String): String = ChromeTranslations.get(locale, "plugin.desktop-ui.tooltip.$name", seekStep)

	val actions = tip("play")
	val sound = tip("mute")
	return TvChromeStrings(
		play = actions.substringBefore(" / "),
		pause = actions.substringAfter(" / "),
		next = tip("next"),
		subtitles = tip("subtitles"),
		language = tip("audio"),
		close = tip("close"),
		previous = tip("previous"),
		seekBack = tip("seekBack"),
		seekForward = tip("seekForward"),
		chapterBack = tip("chapterPrev"),
		chapterForward = tip("chapterNext"),
		mute = sound.substringBefore(" / "),
		unmute = sound.substringAfter(" / "),
		aspectRatio = tip("aspectRatio"),
		theater = tip("theater"),
		pictureInPicture = tip("pip"),
		speed = tip("speed"),
		quality = tip("quality"),
		playlist = tip("playlist"),
		settings = tip("settings"),
		back = ChromeTranslations.get(locale, "plugin.desktop-ui.menu.back"),
		cast = ChromeTranslations.get(locale, "plugin.desktop-ui.button.cast"),
		fullscreen = tip("fullscreen"),
		episodes = ChromeTranslations.get(locale, "plugin.desktop-ui.menu.episodes"),
		loading = ChromeTranslations.get(locale, "plugin.desktop-ui.message.loading"),
		buffering = ChromeTranslations.get(locale, "plugin.desktop-ui.message.buffering"),
		error = ChromeTranslations.get(locale, "plugin.desktop-ui.message.error"),
		volumeMessage = ChromeTranslations.get(locale, "plugin.desktop-ui.message.volume"),
		mutedMessage = ChromeTranslations.get(locale, "plugin.desktop-ui.message.muted"),
		unmutedMessage = ChromeTranslations.get(locale, "plugin.desktop-ui.message.unmuted"),
		offValue = ChromeTranslations.get(locale, "plugin.desktop-ui.menu.off"),
	).withSkipLabels(locale)
}

// The app supplies these prompts outside the web desktop translation table.
private fun TvChromeStrings.withSkipLabels(locale: String): TvChromeStrings =
	when (locale.substringBefore('-').lowercase()) {
		"nl" -> copy(skipIntro = "Intro overslaan", skipOutro = "Aftiteling overslaan")
		else -> this
	}

public data class TvChromeStrings(
	val play: String = "Play",
	val pause: String = "Pause",
	val next: String = "Next",
	val restart: String = "Restart",
	val subtitles: String = "Subtitles",
	val episodes: String = "Episodes",
	val loading: String = "Loading…",
	// The other two the message channel needs. There were no fields for them, so
	// the chrome had nothing to say while a stream stalled or a decode failed —
	// and `loading` had a field and no mapping, which is why it read "Loading" in
	// every one of the seventy-nine locales that already carry the word.
	val buffering: String = "Buffering…",
	val error: String = "Something went wrong trying to play this item",
	val resume: String = "Resume",
	val language: String = "Language",
	val searchSubtitles: String = "Search online",
	// Appended rather than placed beside the other transport labels, because a
	// data class is positional to anyone who constructed one that way and
	// inserting a field in the middle would silently move their arguments along.
	val close: String = "Close",
	val previous: String = "Previous",
	val seekBack: String = ChromeTranslations.get("en", "plugin.desktop-ui.tooltip.seekBack"),
	val seekForward: String = ChromeTranslations.get("en", "plugin.desktop-ui.tooltip.seekForward"),
	val chapterBack: String = "Previous chapter",
	val chapterForward: String = "Next chapter",
	val mute: String = "Mute",
	val unmute: String = "Unmute",
	val aspectRatio: String = "Aspect ratio",
	val theater: String = "Theater mode",
	val pictureInPicture: String = "Picture-in-picture",
	val speed: String = "Playback speed",
	val quality: String = "Quality",
	val playlist: String = "Playlist",
	val settings: String = "Settings",
	// Two labels for one button, because the glyph swaps and the label has to
	// swap with it. A fullscreen control still announcing "Fullscreen" while
	// the player is fullscreen tells a screen-reader user the opposite of what
	// pressing it does.
	val fullscreen: String = "Fullscreen",
	val exitFullscreen: String = "Exit fullscreen",
	// The skip prompt's two labels, in his wording.
	val skipIntro: String = "Skip intro",
	val skipOutro: String = "Skip outro",
	// The top bar's two, appended for the same positional reason as the rest.
	val back: String = "Back",
	val cast: String = "Cast to device",
	// What each thumbnail on the television's seek strip announces itself as,
	// followed by the moment it shows. His own is the literal "Seek preview" and
	// the web has no key for it — there is no strip in a browser — so this is one
	// of the handful that cannot be read out of the generated table and has to be
	// supplied by a host that wants it translated.
	val seekPreview: String = "Seek preview",
	// The three message-channel notices the web shows and this had no fields
	// for, so a viewer changing the volume or muting got nothing on screen while
	// the browser says so every time. `{level}` is the web's own placeholder.
	val volumeMessage: String = "Volume: {level}%",
	val mutedMessage: String = "Muted",
	val unmutedMessage: String = "Unmuted",
	// What a track change says. A styled subtitle is fetched, its fonts fetched
	// after it and only then rasterised, so the seconds between the press and
	// the first cue looked to a viewer exactly like a press that did nothing.
	val offValue: String = "Off",
	// Said when a chosen subtitle file never arrives. The web has no key for it
	// (its sidecar path fails silently), so it cannot be read out of the generated
	// table and a host that wants it translated supplies it, like seekPreview.
	val subtitleLoadFailed: String = "Subtitles could not be loaded",
)

internal const val BOTTOM_BAR_TAG = "tv-bottom-bar"
