// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ass

import android.app.ActivityManager
import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.Effect
import androidx.media3.common.util.UnstableApi
import tv.nomercy.libass.AssFrameCompositor
import tv.nomercy.libass.AssRenderer
import tv.nomercy.player.core.media.PlaylistItem
import tv.nomercy.player.core.ports.ItemVideoEffect
import tv.nomercy.player.video.item.VideoPlaylistItem
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Draws styled subtitles into the decoded video, for items that carry an ASS or SSA track.
 *
 * Pass it to the Android backend as its video effect, then [attach] the ASS plugin. An app that
 * uses it adds `androidx.media3:media3-effect` to its own build.
 *
 * A device with less than [minimumMemoryBytes] cannot hold the extra video frames without
 * stuttering, so [supports] refuses every item there and the app shows its `AssSubtitleLayer`.
 */
@OptIn(UnstableApi::class)
public class AssVideoEffect(
	deviceMemoryBytes: Long,
	minimumMemoryBytes: Long = DEFAULT_MINIMUM_MEMORY_BYTES,
) : ItemVideoEffect {
	/** Reads the memory of the device it runs on. */
	public constructor(context: Context) : this(deviceMemoryBytes(context))

	/** Held for every draw. GL only tries it once the subtitles hold up the video. */
	internal val lock: ReentrantLock = ReentrantLock()

	// The two decoder contexts share one native renderer and its reusable masks.
	// Switching owner always forces a new composite before reading its pixels.
	@Volatile
	internal var renderer: AssRenderer? = null
		set(value) =
			lock.withLock {
				field = value
				invalidate()
			}
	internal val compositor: AssFrameCompositor = AssFrameCompositor()

	@Volatile
	internal var owner: Any? = null

	/** Repaints the paused picture. */
	@Volatile
	internal var redraw: () -> Unit = {}
		private set
	internal var pausedOverlay: AssPreview? = null

	@Volatile
	private var changes: TrackChanges? = null

	/** The next draw reads a new track or new fonts, which can take a TV half a second. */
	internal val changed: Boolean get() = owner == null || changes?.ongoing == true

	private val hasEnoughMemory: Boolean = deviceMemoryBytes >= minimumMemoryBytes

	override fun supports(item: PlaylistItem): Boolean = hasEnoughMemory && hasStyledSubtitle(item)

	override fun invoke(): Effect = AssGlEffect(VideoAssOverlay(this))

	/** Draws with the [plugin]'s renderer, and calls [redraw] after a track or font change. */
	public fun attach(
		plugin: AssSubtitlesPlugin,
		redraw: () -> Unit,
	) {
		this.redraw = redraw
		changes = plugin.changes
		renderer = plugin.renderer()
		plugin.onFrameInvalidated = {
			invalidate()
			redraw()
		}
	}

	/** Drops the renderer, so it can be released. */
	public fun detach() {
		redraw = {}
		changes = null
		renderer = null
	}

	internal fun invalidate(): Unit =
		lock.withLock {
			val lost = owner
			owner = null
			pausedOverlay?.invalidated(lost)
		}

	public companion object {
		/** Between a 2 GB box, which stutters, and a 3 GB one, which reports about 2.8 GB. */
		public const val DEFAULT_MINIMUM_MEMORY_BYTES: Long = 2_500L * 1024 * 1024
	}
}

private fun hasStyledSubtitle(item: PlaylistItem): Boolean =
	item is VideoPlaylistItem && item.subtitles.any { isStyledSubtitle(it.format, it.url) }

private fun deviceMemoryBytes(context: Context): Long {
	val info = ActivityManager.MemoryInfo()
	context.getSystemService(ActivityManager::class.java)?.getMemoryInfo(info)
	return info.totalMem
}
