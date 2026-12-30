// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.tv

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import tv.nomercy.player.core.media.Chapter
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.core.player.PlayerState
import tv.nomercy.player.core.ports.AudioTrack
import tv.nomercy.player.core.ports.SubtitleTrack
import tv.nomercy.player.video.NMVideoPlayer
import tv.nomercy.player.video.input.TvKeyHandlerPlugin
import tv.nomercy.player.video.tv.TvChapter
import tv.nomercy.player.video.tv.TvChromeCallbacks
import tv.nomercy.player.video.tv.TvChromeContent
import tv.nomercy.player.video.tv.TvChromeController
import tv.nomercy.player.video.tv.TvContentCallbacks
import tv.nomercy.player.video.tv.TvEpisode
import tv.nomercy.player.video.tv.TvTrack
import tv.nomercy.player.video.tv.TvTransportState
import tv.nomercy.player.video.ui.chrome.chromeItemOf
import tv.nomercy.player.video.ui.chrome.menus.subtitleLabel
import tv.nomercy.player.video.ui.chrome.rememberChromeLocale
import tv.nomercy.player.video.ui.chrome.rememberChromeScheduler
import tv.nomercy.player.video.ui.chrome.rememberPresentedSecondKey
import tv.nomercy.player.video.ui.chrome.rememberViewModeRevision
import tv.nomercy.player.video.ui.chrome.shownSecond
import tv.nomercy.player.video.ui.offersPause
import tv.nomercy.player.video.ui.thumbnails.PreviewSprite

public class TvChrome(
	public val controller: TvChromeController,
	public val transport: TvTransportState,
	public val content: TvChromeContent,
	public val sprite: PreviewSprite? = null,
)

private val noSearch: () -> Unit = {}

internal val TvChromeController.hasSearch: Boolean
	get() {
		val handler = callbacks
		return handler is PlayerTvCallbacks && handler.hasSearch()
	}

@Composable
public fun rememberTvChrome(
	player: NMVideoPlayer,
	episodes: List<TvEpisode> = emptyList(),
	onExit: () -> Unit = {},
	onSelectEpisode: (String) -> Unit = {},
	onSearchSubtitles: () -> Unit = noSearch,
	previewSprite: PreviewSprite? = null,
): TvChrome {
	val scope = rememberCoroutineScope()
	val snapshot by player.stateFlow.collectAsState()
	rememberViewModeRevision(player)
	var preview by remember(player) { mutableStateOf<Float?>(null) }
	val latestExit by rememberUpdatedState(onExit)
	val latestSearch by rememberUpdatedState(onSearchSubtitles)
	val select = episodeSelection(player, episodes, scope, onSelectEpisode)
	val scheduler = rememberChromeScheduler()
	val controller =
		remember(player, scheduler) {
			val callbacks =
				PlayerTvCallbacks(player, scope, { latestExit() }, { latestSearch !== noSearch }) { preview = it }
			val content = PlayerTvContent(player, scope, select) { latestSearch() }
			TvChromeController(callbacks, scheduler, content = content)
		}
	DropScrubOnItemChange(snapshot.item?.id, controller)
	DisposableEffect(controller) { onDispose(controller::dispose) }
	val playing = snapshot.playState == PlayState.PLAYING
	LaunchedEffect(controller, playing) {
		if (playing) controller.dismissPreScreen()
		controller.onPlaybackChanged(playing)
	}
	rememberPresentedSecondKey(player, playing)
	return TvChrome(
		controller,
		transportOf(player, snapshot, preview),
		contentOf(player, snapshot, episodes, rememberChromeLocale()),
		previewSprite,
	)
}

@Composable
private fun episodeSelection(
	player: NMVideoPlayer,
	episodes: List<TvEpisode>,
	scope: CoroutineScope,
	onSelect: (String) -> Unit,
): (String) -> Unit {
	val host by rememberUpdatedState(onSelect)
	val local by rememberUpdatedState(episodes.isEmpty())
	return remember(player) {
		{ identifier ->
			if (local && player.queue().any { it.id == identifier }) {
				scope.launch { player.item(identifier, autoplay = true) }
			} else {
				host(identifier)
			}
		}
	}
}

private fun transportOf(
	player: NMVideoPlayer,
	snapshot: PlayerState,
	preview: Float?,
): TvTransportState =
	TvTransportState(
		isPlaying = snapshot.offersPause,
		timeSeconds = shownSecond(preview, player, snapshot),
		durationSeconds = snapshot.duration,
		chapters = player.chapters().map(::tvChapterOf),
		seekStep = (player.getPlugin(TvKeyHandlerPlugin.id) as? TvKeyHandlerPlugin)?.arrowStep() ?: snapshot.seekStep,
	)

private fun contentOf(
	player: NMVideoPlayer,
	snapshot: PlayerState,
	episodes: List<TvEpisode>,
	locale: String,
): TvChromeContent =
	TvChromeContent(
		item = chromeItemOf(snapshot.item),
		episodes =
			episodes.ifEmpty {
				player.queue().mapNotNull { item ->
					val title = item.title?.takeIf { it.isNotBlank() }
					val current = item.id == snapshot.item?.id
					title?.let { TvEpisode(item.id, it, chromeItemOf(item)?.description, current) }
				}
			},
		audioTracks = player.audioTracks().map { tvTrackOf(it, player.audioTrack()) },
		subtitleTracks =
			player.subtitles().mapIndexed { index, track ->
				tvTrackOf(track, player.subtitle(), subtitleLabel(track, index, locale))
			},
	)

@Composable
private fun DropScrubOnItemChange(
	itemId: String?,
	controller: TvChromeController,
) {
	var shownItemId: String? by remember { mutableStateOf(itemId) }
	LaunchedEffect(itemId) {
		if (itemId != shownItemId) {
			shownItemId = itemId
			controller.onItemChanged()
		}
	}
}

internal fun tvChapterOf(chapter: Chapter): TvChapter = TvChapter(chapter.startTime, chapter.title)

internal fun tvTrackOf(
	track: AudioTrack,
	current: AudioTrack?,
): TvTrack = TvTrack(track.id, track.label, track.language, track.id == current?.id)

internal fun tvTrackOf(
	track: SubtitleTrack,
	current: SubtitleTrack?,
	label: String,
): TvTrack = TvTrack(track.id, label, track.language, track.id == current?.id)

private class PlayerTvCallbacks(
	private val player: NMVideoPlayer,
	private val scope: CoroutineScope,
	private val onExit: () -> Unit,
	val hasSearch: () -> Boolean,
	private val onPreview: (Float?) -> Unit,
) : TvChromeCallbacks {
	override fun play() {
		scope.launch { player.play() }
	}

	override fun pause() {
		scope.launch { player.pause() }
	}

	override fun togglePlay() {
		scope.launch { player.togglePlayback() }
	}

	override fun seek(seconds: Float) {
		onPreview(null)
		scope.launch { player.time(seconds.toDouble()) }
	}

	override fun overrideTime(seconds: Float?): Unit = onPreview(seconds)

	override fun restart() {
		scope.launch {
			player.time(0.0)
			player.play()
		}
	}

	override fun next() {
		scope.launch { player.next() }
	}

	override fun exitPlayer(): Unit = onExit()
}

private class PlayerTvContent(
	private val player: NMVideoPlayer,
	private val scope: CoroutineScope,
	private val onSelectEpisode: (String) -> Unit,
	private val onSearchSubtitles: () -> Unit,
) : TvContentCallbacks {
	override fun selectEpisode(id: String): Unit = onSelectEpisode(id)

	override fun selectAudioTrack(id: String) {
		player.audioTracks().firstOrNull { it.id == id }?.let { track ->
			scope.launch { player.audioTrack(track) }
		}
	}

	override fun selectSubtitleTrack(id: String) {
		scope.launch { player.subtitle(player.subtitles().firstOrNull { it.id == id }) }
	}

	override fun searchSubtitlesOnline(): Unit = onSearchSubtitles()
}
