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
import tv.nomercy.player.core.plugins.cast.CastRemoteSession
import tv.nomercy.player.core.plugins.cast.CastSenderOptions
import tv.nomercy.player.core.plugins.cast.CastSession
import tv.nomercy.player.music.NMMusicPlayer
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

    override fun defaultContentType(): String = MUSIC_CONTENT_TYPE
}

// Top level and private, so it stays out of the public JVM surface (a companion const becomes a static field).
private const val MUSIC_CONTENT_TYPE: String = "audio/mpeg"
