// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video

import kotlinx.coroutines.CoroutineScope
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
) {
	val current: VideoPlaylistItem = item() as? VideoPlaylistItem ?: return
	when {
		source != null -> publishChapters(current, scope, keepEmpty = true) { source.load(current) }
		current.chapters.isNotEmpty() -> chapters(current.chapters)
		else ->
			current.chapterFile?.let { file ->
				publishChapters(current, scope, keepEmpty = false) {
					ChapterCues.parse(fetch(file, FetchOptions()).body)
				}
			}
	}
}

// Launched: the item event is synchronous. A viewer can skip on while the load is in
// flight, so the item is read again before anything is published.
private fun NMVideoPlayer.publishChapters(
	current: VideoPlaylistItem,
	scope: CoroutineScope,
	keepEmpty: Boolean,
	load: suspend () -> List<Chapter>,
) {
	scope.launch {
		val loaded: List<Chapter> =
			runCatching { load() }
				.onFailure { rootLogger.warn("chapters did not load (${it::class.simpleName})") }
				.getOrElse { emptyList() }
		val publishes: Boolean = keepEmpty || loaded.isNotEmpty()
		if (publishes && item() === current) chapters(loaded)
	}
}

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
