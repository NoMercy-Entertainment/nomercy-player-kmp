// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ass

import androidx.annotation.OptIn
import androidx.media3.common.Effect
import androidx.media3.common.util.UnstableApi
import tv.nomercy.player.core.media.PlaylistItem
import tv.nomercy.player.core.ports.ItemVideoEffect
import tv.nomercy.player.video.item.VideoPlaylistItem
import tv.nomercy.player.video.subtitles.AssFrameCompositor
import tv.nomercy.player.video.subtitles.AssRenderer

/**
 * Draws styled subtitles into the decoded video, for items that carry an ASS or SSA track.
 *
 * Pass it to the Android backend as its video effect, then [attach] the ASS plugin. An app that
 * uses it adds `androidx.media3:media3-effect` to its own build.
 */
@OptIn(UnstableApi::class)
public class AssVideoEffect : ItemVideoEffect {
	// The two decoder contexts share one native renderer and its reusable masks.
	// Switching owner always forces a new composite before reading its pixels.
	@Volatile
	internal var renderer: AssRenderer? = null
		@Synchronized set(value) {
			field = value
			invalidate()
		}
	internal val compositor: AssFrameCompositor = AssFrameCompositor()
	internal var owner: Any? = null
	internal var pausedOverlay: AssPreview? = null

	override fun supports(item: PlaylistItem): Boolean =
		item is VideoPlaylistItem && item.subtitles.any { isStyledSubtitle(it.format, it.url) }

	override fun invoke(): Effect = AssGlEffect(VideoAssOverlay(this))

	/** Draws with the [plugin]'s renderer, and calls [redraw] after a track or font change. */
	public fun attach(
		plugin: AssSubtitlesPlugin,
		redraw: () -> Unit,
	) {
		renderer = plugin.renderer()
		plugin.onFrameInvalidated = {
			invalidate()
			redraw()
		}
	}

	/** Drops the renderer, so it can be released. */
	public fun detach() {
		renderer = null
	}

	@Synchronized
	internal fun invalidate() {
		val lost = owner
		owner = null
		pausedOverlay?.invalidated(lost)
	}
}
