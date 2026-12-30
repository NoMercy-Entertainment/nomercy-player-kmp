// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import tv.nomercy.player.core.cues.ChapterCues
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.media.Chapter
import tv.nomercy.player.core.media.PlaylistItem
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.ports.FetchOptions
import tv.nomercy.player.core.ports.SubtitleRenderer
import tv.nomercy.player.core.ports.SubtitleTrack
import tv.nomercy.player.video.item.VideoPlaylistItem
import tv.nomercy.player.video.thumbnails.ItemThumbnails
import tv.nomercy.player.core.ports.ChapterSource as ChapterProvider
import tv.nomercy.player.core.ports.SubtitleStyleStore as StyleStore

/** Where the chapters of an item come from. Given to setup(), it replaces inline chapters and the sidecar. */
public interface ChapterSource : ChapterProvider

/** Keeps the viewer's subtitle style from one player to the next. */
public interface SubtitleStyleStore : StyleStore

/** The video parts `NMVideoPlayer.setup` puts in place of the built-in ones. Null keeps the built-in one. */
public data class VideoSubsystems(
	/** Builds the text of one cue from its markup. An `AnnotatedString` keeps its styling in the view. */
	val subtitleRenderer: SubtitleRenderer<CharSequence>? = null,
	val chapterSource: (() -> ChapterSource)? = null,
	val subtitleStyleStore: SubtitleStyleStore? = null,
)

internal class ItemSources(
	private val player: NMVideoPlayer,
	private val scope: CoroutineScope,
) {
	val thumbnails = ItemThumbnails()
	private var chapterSource: ChapterProvider? = null
	private var chapterLoad: Job? = null

	fun configure(make: (() -> ChapterProvider)?) {
		if (chapterSource == null) chapterSource = make?.invoke()
	}

	fun read(item: PlaylistItem?) {
		chapterLoad?.cancel()
		chapterLoad = player.adoptItemChapters(chapterSource, scope)
		thumbnails.read(item, player, scope)
		player.emit(VideoEvents.Previews, PreviewsChange((item as? VideoPlaylistItem)?.previewSpriteUrl))
	}

	fun clear() {
		chapterLoad?.cancel()
		thumbnails.clear()
	}

	fun release() {
		chapterSource?.unload()
		chapterSource = null
	}
}

internal fun PlaylistItem?.sidecarSubtitles(): List<SubtitleTrack> =
	(this as? VideoPlaylistItem)
		?.subtitles
		.orEmpty()
		.filter { !it.url.isNullOrBlank() }
		.distinctBy { it.url }

internal fun PlayerConfig.identifySubtitle(track: SubtitleTrack): SubtitleTrack {
	val generator = idGenerator ?: return track
	return if (track.id.isBlank()) track.copy(id = "subtitle-runtime-${generator.next()}") else track
}

// A given source replaces the item's inline chapters and its sidecar file.
internal fun NMVideoPlayer.adoptItemChapters(
	source: ChapterProvider?,
	scope: CoroutineScope,
): Job? {
	val current: VideoPlaylistItem = queue.item() as? VideoPlaylistItem ?: return null
	val file: String? = current.chapterFile
	val useInline: Boolean = current.chapters.isNotEmpty() || file == null
	if (source == null && useInline) {
		chapters(current.chapters)
		return null
	}
	if (chapters().isNotEmpty()) chapters(emptyList())
	return scope.launch {
		val loaded: List<Chapter> = loadChapters(current, source, file)
		if (isActive && queue.item() === current) chapters(loaded)
	}
}

private suspend fun NMVideoPlayer.loadChapters(
	current: VideoPlaylistItem,
	source: ChapterProvider?,
	file: String?,
): List<Chapter> =
	runCatching {
		source?.load(current) ?: ChapterCues.parse(fetch(requireNotNull(file), FetchOptions()).body)
	}.onFailure { cause ->
		if (cause is CancellationException) throw cause
		rootLogger.warn("chapters did not load (${cause::class.simpleName})")
	}.getOrElse { emptyList() }

// The stored style comes first, so restoring it does not save it back.
internal suspend fun NMVideoPlayer.keepSubtitleStyle(
	store: StyleStore,
	scope: CoroutineScope,
) {
	val failed: (Throwable) -> Unit = { rootLogger.warn("[subtitleStyleStore] failed", it) }
	runCatching { store.load()?.let { subtitleStyle(it) } }.onFailure(failed)
	on(CoreEvents.SubtitleStyle) { style ->
		scope.launch { runCatching { store.save(style) }.onFailure(failed) }
	}
}
