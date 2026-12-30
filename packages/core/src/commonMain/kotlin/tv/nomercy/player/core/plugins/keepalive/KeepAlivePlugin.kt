// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.plugins.keepalive

import kotlinx.coroutines.flow.StateFlow
import tv.nomercy.player.core.KIT_VERSION
import tv.nomercy.player.core.plugin.Plugin
import tv.nomercy.player.core.plugin.PluginManifest

public class KeepAlivePlugin(
	private val gate: KeepAliveGate,
	private val userEnabled: StateFlow<Boolean>,
	private val foregrounded: StateFlow<Boolean>,
) : Plugin<Unit>() {
	public companion object Manifest : PluginManifest {
		override val id: String = "keep-alive"
		override val version: String = KIT_VERSION
	}

	override val manifest: PluginManifest get() = Manifest

	override fun use() {
		listen(userEnabled, gate::setUserEnabled)
		listen(foregrounded, gate::setForegrounded)
	}

	override fun dispose(): Unit = gate.dispose()
}
