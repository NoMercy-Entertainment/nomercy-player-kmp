// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.thumbnails

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import tv.nomercy.player.core.errors.PlayerError
import tv.nomercy.player.core.ports.FetchOptions
import tv.nomercy.player.core.ports.UrlCategory
import tv.nomercy.player.video.NMVideoPlayer
import tv.nomercy.player.video.thumbnails.SpriteCue
import tv.nomercy.player.video.thumbnails.spriteFrameHeight
import tv.nomercy.player.video.thumbnails.spriteFrameWidth

@Composable
internal fun sourcePreview(
	player: NMVideoPlayer,
	seconds: Double,
): PreviewSprite? {
	val cue = player.thumbnailAt(seconds) ?: return null
	return key(player, cue.url) {
		val sheet by produceState<ByteArray?>(null) { value = player.readSheet(cue.url) }
		val scope = rememberCoroutineScope()
		val sprite =
			remember(sheet, cue) {
				sheet?.let { bytes ->
					spriteTileSource(bytes, listOf(cue.crop()), scope)?.let { tiles ->
						PreviewSprite(listOf(cue.displaySize()), tiles)
					}
				}
			}
		DisposableEffect(sprite) { onDispose { sprite?.release() } }
		sprite
	}
}

private suspend fun NMVideoPlayer.readSheet(path: String): ByteArray? =
	try {
		val address = resolveUrl(path, UrlCategory.SPRITE)
		fetch(address.href, FetchOptions()).bytes
	} catch (cause: PlayerError) {
		rootLogger.warn("Thumbnail image failed", cause)
		null
	}

// Standalone images have no crop. Both tile decoders clamp the region to the image.
private fun SpriteCue.crop(): SpriteCue =
	if (width == 0 && height == 0) copy(x = 0, y = 0, width = Int.MAX_VALUE, height = Int.MAX_VALUE) else this

private fun SpriteCue.displaySize(): SpriteCue =
	if (width == 0 && height == 0) {
		copy(width = spriteFrameWidth(emptyList()), height = spriteFrameHeight(emptyList()))
	} else {
		this
	}
