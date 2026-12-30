// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.thumbnails

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import tv.nomercy.player.core.cues.SpriteCue
import tv.nomercy.player.core.errors.PlayerError
import tv.nomercy.player.core.media.PlaylistItem
import tv.nomercy.player.core.ports.ThumbnailSource
import tv.nomercy.player.video.NMVideoPlayer

internal class ItemThumbnails {
	private var source: ThumbnailSource? = null
	private var loading: Job? = null
	private var ready = false

	fun read(
		item: PlaylistItem?,
		player: NMVideoPlayer,
		scope: CoroutineScope,
	) {
		clear()
		if (item == null) return
		val current = source ?: player.options().thumbnailSource?.invoke() ?: return
		source = current
		loading =
			scope.launch {
				try {
					val loaded = current.load(item)
					if (isActive) ready = loaded
				} catch (cause: PlayerError) {
					player.rootLogger.warn("Thumbnail load failed", cause)
				}
			}
	}

	fun clear() {
		loading?.cancel()
		ready = false
		if (loading != null) source?.unload()
		loading = null
	}

	fun lookup(seconds: Double): SpriteCue? = if (ready) source?.lookup(seconds) else null
}
