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
import tv.nomercy.player.core.events.SubtitleStyle
import tv.nomercy.player.core.media.Chapter
import tv.nomercy.player.core.media.PlaylistItem
import tv.nomercy.player.core.ports.FetchOptions
import tv.nomercy.player.core.ports.SubtitleRenderer
import tv.nomercy.player.video.item.VideoPlaylistItem

/** Where the chapters of an item come from. Given to setup(), it replaces inline chapters and the sidecar. */
public interface ChapterSource {
	/** A failure means the item has no chapters. */
	public suspend fun load(item: PlaylistItem): List<Chapter>

	public fun current(timeSeconds: Double): Chapter?

	public fun all(): List<Chapter>

	public fun unload()
}

/** Keeps the viewer's subtitle style from one player to the next. */
public interface SubtitleStyleStore {
	public suspend fun load(): SubtitleStyle?

	public suspend fun save(style: SubtitleStyle)

	public suspend fun clear()
}

/** The video parts `NMVideoPlayer.setup` puts in place of the built-in ones. Null keeps the built-in one. */
public data class VideoSubsystems(
	/** Builds the text of one cue from its markup. An `AnnotatedString` keeps its styling in the view. */
	val subtitleRenderer: SubtitleRenderer<CharSequence>? = null,
	val chapterSource: (() -> ChapterSource)? = null,
	val subtitleStyleStore: SubtitleStyleStore? = null,
)

// A given source replaces the item's inline chapters and its sidecar file.
internal fun NMVideoPlayer.adoptItemChapters(
	source: ChapterSource?,
	scope: CoroutineScope,
): Job? {
	val current: VideoPlaylistItem = item() as? VideoPlaylistItem ?: return null
	val file: String? = current.chapterFile
	val useInline: Boolean = current.chapters.isNotEmpty() || file == null
	if (source == null && useInline) {
		chapters(current.chapters)
		return null
	}
	if (chapters().isNotEmpty()) chapters(emptyList())
	return scope.launch {
		val loaded: List<Chapter> = loadChapters(current, source, file)
		if (isActive && item() === current) chapters(loaded)
	}
}

private suspend fun NMVideoPlayer.loadChapters(
	current: VideoPlaylistItem,
	source: ChapterSource?,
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
	store: SubtitleStyleStore,
	scope: CoroutineScope,
) {
	val failed: (Throwable) -> Unit = { rootLogger.warn("[subtitleStyleStore] failed", it) }
	runCatching { store.load()?.let { subtitleStyle(it) } }.onFailure(failed)
	on(CoreEvents.SubtitleStyle) { style ->
		scope.launch { runCatching { store.save(style) }.onFailure(failed) }
	}
}
