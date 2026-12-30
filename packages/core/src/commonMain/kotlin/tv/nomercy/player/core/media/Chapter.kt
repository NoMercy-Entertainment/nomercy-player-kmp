// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.media

import tv.nomercy.player.core.controllers.CHAPTER_RESTART_SECONDS

/** Times are seconds. A standalone chapter has no index or known end. */
public data class Chapter(
	@get:Deprecated("Use start", ReplaceWith("start"))
	val startTime: Double,
	val title: String,
	val imageUrl: String? = null,
	val synthetic: Boolean = false,
) {
	public val start: Double = startTime
	public var end: Double? = null
		private set
	public var index: Int? = null
		private set

	public constructor(
		start: Number,
		title: String,
		imageUrl: String? = null,
		synthetic: Boolean = false,
	) : this(startTime = start.toDouble(), title = title, imageUrl = imageUrl, synthetic = synthetic)

	public constructor(
		index: Int,
		start: Double,
		end: Double?,
		title: String,
		imageUrl: String? = null,
	) : this(startTime = start, title = title, imageUrl = imageUrl) {
		this.index = index
		this.end = end
	}

	internal fun positioned(
		position: Int,
		until: Double?,
	): Chapter =
		copy().also {
			it.index = position
			it.end = until
		}
}

internal fun List<Chapter>.withBounds(duration: Double? = null): List<Chapter> =
	mapIndexed { index, chapter ->
		val end = getOrNull(index + 1)?.start ?: duration ?: chapter.end
		chapter.positioned(index, end?.takeIf { it > chapter.start })
	}

public class ChapterTrack(
	chapters: List<Chapter>,
) {
	public val chapters: List<Chapter> =
		chapters
			.distinctBy { it.start }
			.sortedBy { it.start }
			.withBounds()

	public fun isEmpty(): Boolean = chapters.isEmpty()

	public fun size(): Int = chapters.size

	public fun at(time: Double): Chapter? = chapters.lastOrNull { it.start <= time }

	public fun indexAt(time: Double): Int = chapters.indexOfLast { it.start <= time }

	public fun nextStart(time: Double): Double? = chapters.firstOrNull { it.start > time }?.start

	public fun previousStart(
		time: Double,
		restartWindow: Double = DEFAULT_RESTART_WINDOW,
	): Double? {
		val current: Chapter = at(time) ?: return null
		if (time - current.start > restartWindow) return current.start
		return chapters.lastOrNull { it.start < current.start }?.start
	}

	public companion object {
		public const val DEFAULT_RESTART_WINDOW: Double = CHAPTER_RESTART_SECONDS
	}
}
