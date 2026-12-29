// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import tv.nomercy.player.core.device.DeviceHost
import tv.nomercy.player.core.device.desktopDeviceHost

internal actual val mpvDeviceHost: DeviceHost? get() = desktopDeviceHost

// The software renderer draws from memory, so only a decoder that copies the picture back can serve it.
internal actual val mpvDecodingOptions: Map<String, String> = mapOf("hwdec" to "auto-copy-safe")

public actual fun defaultPlatform(): Platform =
	object : Platform {
		override val wakeLock: WakeLock = NoopWakeLock
		override val network: NetworkMonitor = StaticNetworkMonitor()
		override val visibility: VisibilityMonitor = AlwaysVisible
		override val capabilities: CapabilitiesProbe = PermissiveCapabilitiesProbe
		override val deviceHost: DeviceHost get() = desktopDeviceHost
	}
