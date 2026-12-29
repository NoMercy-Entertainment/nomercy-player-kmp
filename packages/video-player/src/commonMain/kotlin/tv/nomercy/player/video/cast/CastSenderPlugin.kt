// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.cast

import kotlinx.coroutines.CoroutineScope
import tv.nomercy.player.core.plugin.PlayerTransportCommands
import tv.nomercy.player.core.plugin.PlayerVolumeCommands
import tv.nomercy.player.core.plugins.cast.CastMediaInfo
import tv.nomercy.player.core.plugins.cast.CastMediaMetadata
import tv.nomercy.player.core.plugins.cast.CastRemoteSession
import tv.nomercy.player.core.plugins.cast.CastSenderOptions
import tv.nomercy.player.core.plugins.cast.CastSession
import tv.nomercy.player.video.NMVideoPlayer
import tv.nomercy.player.video.item.VideoPlaylistItem
import tv.nomercy.player.core.plugins.cast.CastSenderPlugin as BaseCastSenderPlugin

/**
 * Video cast sender: the core plugin, routing playback through a [CastBackend]
 * so the receiver is the only output and the player's clock, transport and
 * media session follow it. The port of the web video player's `CastSenderPlugin`
 * and the twin of the music player's.
 */
public open class CastSenderPlugin(
	private val player: NMVideoPlayer,
	private val scope: CoroutineScope,
	session: CastSession?,
	opts: CastSenderOptions = CastSenderOptions(),
) : BaseCastSenderPlugin(
		PlayerTransportCommands(player, scope),
		PlayerVolumeCommands(player, scope),
		session,
		opts,
	) {
	private var castBackend: CastBackend? = null
	private var unwrapBackend: (() -> Unit)? = null

	override fun routesPlayback(): Boolean = true

	// The item's picture, and for an episode its series, season and number: the web sender's fields.
	override fun currentMediaInfo(): CastMediaInfo? =
		super.currentMediaInfo()?.let { media ->
			val current = item() as? VideoPlaylistItem
			val extras: Map<String, Any?> = current?.let { pictureOf(it) + episodeOf(it) }.orEmpty()
			if (extras.isEmpty()) media else media.showing(extras)
		}

	private fun CastMediaInfo.showing(extras: Map<String, Any?>): CastMediaInfo {
		val shown: CastMediaMetadata = metadata ?: CastMediaMetadata()
		return copy(metadata = shown.copy(extras = shown.extras + extras))
	}

	private fun pictureOf(current: VideoPlaylistItem): Map<String, Any?> {
		val art: String? = current.image ?: current.poster ?: current.thumbnail
		return if (art.isNullOrEmpty()) emptyMap() else mapOf("images" to listOf(mapOf("url" to art)))
	}

	private fun episodeOf(current: VideoPlaylistItem): Map<String, Any?> {
		val show: String = current.show?.takeIf { it.isNotEmpty() } ?: return emptyMap()
		return buildMap {
			put("subtitle", show)
			put("seriesTitle", show)
			current.season?.let { put("season", it) }
			current.episode?.let { put("episode", it) }
		}
	}

	override suspend fun attachRemote(remote: CastRemoteSession) {
		unwrapBackend = player.wrapBackend { inner -> CastBackend(inner, scope).also { castBackend = it } }
		castBackend?.attach(remote)
	}

	override fun detachRemote(resume: Boolean) {
		castBackend?.detach(resume)
		unwrapBackend?.invoke()
		castBackend = null
		unwrapBackend = null
	}
}
