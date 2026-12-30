// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.plugins.cast

import kotlinx.coroutines.CoroutineScope
import tv.nomercy.player.core.controllers.ComposedPlayer
import tv.nomercy.player.core.plugin.PlayerTransportCommands
import tv.nomercy.player.core.plugin.PlayerVolumeCommands

public abstract class RoutingCastSenderPlugin(
	player: ComposedPlayer,
	scope: CoroutineScope,
	session: CastSession?,
	opts: CastSenderOptions,
) : CastSenderPlugin(
		PlayerTransportCommands(player, scope),
		PlayerVolumeCommands(player, scope),
		session,
		opts,
	) {
	private var output: CastBackend? = null
	private var restore: (() -> Unit)? = null

	protected abstract fun installOutput(bind: (CastBackend) -> Unit): () -> Unit

	override fun routesPlayback(): Boolean = true

	override suspend fun attachRemote(remote: CastRemoteSession) {
		restore = installOutput { output = it }
		output?.attach(remote)
	}

	override fun detachRemote(resume: Boolean) {
		output?.detach(resume)
		restore?.invoke()
		output = null
		restore = null
	}
}
