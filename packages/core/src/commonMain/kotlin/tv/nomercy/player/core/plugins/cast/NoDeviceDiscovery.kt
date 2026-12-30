// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.plugins.cast

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

public open class NoDeviceDiscovery : DeviceDiscovery {
	private val nothing = MutableStateFlow<List<RemoteDevice>>(emptyList())

	override val devices: StateFlow<List<RemoteDevice>> = nothing.asStateFlow()

	override fun start(): Unit = Unit

	override fun stop(): Unit = Unit
}
