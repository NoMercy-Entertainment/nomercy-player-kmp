// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import tv.nomercy.player.core.device.AppleDeviceHost
import tv.nomercy.player.core.device.DeviceHost

/** One host per app, for the platform and for every engine. */
internal val appleDeviceHost: DeviceHost by lazy { AppleDeviceHost() }

public actual fun defaultPlatform(): Platform =
	object : Platform {
		override val wakeLock: WakeLock = NoopWakeLock
		override val network: NetworkMonitor = StaticNetworkMonitor()
		override val visibility: VisibilityMonitor = defaultVisibilityMonitor()
		override val capabilities: CapabilitiesProbe = PermissiveCapabilitiesProbe
		override val deviceHost: DeviceHost get() = appleDeviceHost
	}
