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

// Above mpv's own network timeout of 10 seconds, so a slow server is reported as what it is.
internal actual val mpvPictureWaitMs: Long? = 15_000L

internal actual val mpvWatchesSilentFiles: Boolean = true

public actual fun defaultPlatform(): Platform =
	object : EnginePlatform, AudioInputRouter by DesktopAudioInput() {
		override val audioOutput: AudioOutputRouter = DesktopOutputProbe()
		override val wakeLock: WakeLock = NoopWakeLock
		override val network: NetworkMonitor = StaticNetworkMonitor()
		override val visibility: VisibilityMonitor = AlwaysVisible
		override val capabilities: CapabilitiesProbe = PermissiveCapabilitiesProbe
		override val deviceHost: DeviceHost get() = desktopDeviceHost
	}
