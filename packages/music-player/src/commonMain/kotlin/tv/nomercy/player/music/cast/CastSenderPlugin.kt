// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.music.cast

import kotlinx.coroutines.CoroutineScope
import tv.nomercy.player.core.plugin.PlayerTransportCommands
import tv.nomercy.player.core.plugin.PlayerVolumeCommands
import tv.nomercy.player.core.plugins.cast.CastMediaInfo
import tv.nomercy.player.core.plugins.cast.CastMediaMetadata
import tv.nomercy.player.core.plugins.cast.CastRemoteSession
import tv.nomercy.player.core.plugins.cast.CastSenderOptions
import tv.nomercy.player.core.plugins.cast.CastSession
import tv.nomercy.player.core.plugins.session.MediaSessionMetadata
import tv.nomercy.player.music.NMMusicPlayer
import tv.nomercy.player.music.item.MusicPlaylistItem
import tv.nomercy.player.core.plugins.cast.CastSenderPlugin as BaseCastSenderPlugin

/**
 * Music cast sender: the core plugin, routing playback through a [CastBackend]
 * so the receiver is the only output and the player's own transport, keys and
 * media session reach it. The port of the web music player's `CastSenderPlugin`.
 */
public open class CastSenderPlugin(
	private val player: NMMusicPlayer,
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

	// The track's cover goes with the load, read in the web sender's order.
	override fun currentMediaInfo(): CastMediaInfo? =
		super.currentMediaInfo()?.let { media ->
			val current = item() as? MusicPlaylistItem
			val art: String? = (current?.image ?: current?.cover)?.takeIf { it.isNotEmpty() }
			if (art == null) media else media.showing(art)
		}

	private fun CastMediaInfo.showing(art: String): CastMediaInfo {
		val shown: CastMediaMetadata = metadata ?: CastMediaMetadata()
		val images = listOf(mapOf("url" to art))
		return copy(metadata = shown.copy(extras = shown.extras + ("images" to images)))
	}

	override fun defaultContentType(): String = MUSIC_CONTENT_TYPE

	override fun nowPlayingMetadata(meta: MediaSessionMetadata): CastMediaMetadata = musicNowPlayingMetadata(meta)
}

/** The web's `MusicTrackMediaMetadata` fields: title, artist, albumName, images. */
internal fun musicNowPlayingMetadata(meta: MediaSessionMetadata): CastMediaMetadata =
	CastMediaMetadata(
		title = meta.title.orEmpty(),
		extras =
			buildMap {
				meta.artist?.takeIf { it.isNotEmpty() }?.let { put("artist", it) }
				meta.album?.takeIf { it.isNotEmpty() }?.let { put("albumName", it) }
				if (meta.artwork.isNotEmpty()) put("images", meta.artwork.map { mapOf("url" to it.src) })
			},
	)

// Top level and private, so it stays out of the public JVM surface (a companion const becomes a static field).
private const val MUSIC_CONTENT_TYPE: String = "audio/mpeg"
