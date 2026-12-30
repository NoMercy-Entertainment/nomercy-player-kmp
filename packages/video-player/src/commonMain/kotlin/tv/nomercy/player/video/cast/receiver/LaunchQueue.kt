// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.cast.receiver

import tv.nomercy.player.core.controllers.ComposedPlayer
import tv.nomercy.player.core.media.PlaylistItem
import tv.nomercy.player.core.ports.SubtitleTrack
import tv.nomercy.player.video.item.VideoPlaylistItem
import tv.nomercy.player.video.item.WatchProgress

/** Makes the television's queue hold what [command] names, and returns the item of it that plays. */
internal fun ComposedPlayer.takeQueue(command: ReceiverCommand.Launch): PlaylistItem? {
	if (command.queue.isEmpty()) return if (command.url.isBlank()) null else takeSingle(command)
	val held = queue()
	val addressed = command.queue.filter { it.url.isNotBlank() }
	val items = addressed.map { sent -> held.appOwn(sent.url) ?: sent.toItem() }
	if (items != held) queue(items)
	if (items.isEmpty()) return null
	val selected = command.queueIndex.coerceIn(command.queue.indices)
	val index = command.queue.take(selected).count { it.url.isNotBlank() }
	return queue()[index.coerceAtMost(items.lastIndex)]
}

private fun ComposedPlayer.takeSingle(command: ReceiverCommand.Launch): PlaylistItem {
	val held = queue()
	val item: ReceiverLaunchItem = command.toItem()
	val at: Int = held.indexOfFirst { samePlace(it.url, command.url) }
	if (at < 0) {
		queue(listOf(item))
		return queue().first()
	}
	// A renewed address replaces the one the television had; an app's own item stays as it is.
	if (held[at] is ReceiverLaunchItem && held[at] != item) {
		queue(held.toMutableList().also { it[at] = item })
	}
	return queue()[at]
}

// The app's own item for this place carries more than a cast load says about it.
private fun List<PlaylistItem>.appOwn(url: String): PlaylistItem? =
	firstOrNull { it !is ReceiverLaunchItem && samePlace(it.url, url) }

// One file under a new address: a renewed token changes only the query. An app's own item
// may hold a path without the server.
internal fun samePlace(
	held: String,
	sent: String,
): Boolean {
	if (held == sent) return true
	val path: String = sent.substringBefore('?')
	// Without a file name the query can be what tells two media apart.
	if (path.substringAfterLast('/').substringAfterLast('.', "").lowercase() !in FILE_ENDINGS) return false
	val own: String = held.substringBefore('?')
	return own == path || (own.startsWith('/') && path.endsWith(own))
}

private val FILE_ENDINGS: Set<String> =
	"m3u8 mpd mp4 mkv webm m4v ts mov mp3 flac m4a aac ogg opus wav vtt ass ssa srt".split(' ').toSet()

private fun ReceiverCommand.Launch.toItem(): ReceiverLaunchItem = ReceiverLaunchItem(url, title, subtitles)

// A cast Launch names a URL and little else: no runtime, no artwork, none of the metadata a
// host's own catalog item carries. An app that resolves the URL to its item replaces this.
internal data class ReceiverLaunchItem(
	override val url: String,
	override val title: String?,
	override val subtitles: List<SubtitleTrack>,
) : VideoPlaylistItem {
	override val id: String = url
	override val durationSeconds: Double? = null
	override val progress: WatchProgress? = null
}
