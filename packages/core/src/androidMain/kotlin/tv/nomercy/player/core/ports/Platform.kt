// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import tv.nomercy.player.core.device.AndroidAudioRouter
import tv.nomercy.player.core.device.DeviceHost
import tv.nomercy.player.core.device.androidDeviceHost

internal actual val mpvDeviceHost: DeviceHost? = null

internal actual val mpvDecodingOptions: Map<String, String> = emptyMap()

internal actual val mpvPictureWaitMs: Long? = null

internal actual val mpvWatchesSilentFiles: Boolean = false

internal actual fun prepareMpvInput(
	source: MpvAddress,
	options: LoadOptions,
): MpvInput = MpvInput(source)

public actual fun defaultPlatform(): Platform =
	object : EnginePlatform, AudioInputRouter by AndroidAudioInput(PlatformEnvironment.requireContext().androidContext) {
		override val audioOutput: AudioOutputRouter by lazy {
			AndroidAudioRouter(PlatformEnvironment.requireContext().androidContext, { null }) { AudioOutputResult.NO_ENGINE }
		}
		override val wakeLock: WakeLock = AndroidScreenWakeLock.shared
		override val network: NetworkMonitor =
			AndroidNetworkMonitor(PlatformEnvironment.requireContext().androidContext)
		override val visibility: VisibilityMonitor = defaultVisibilityMonitor()
		override val capabilities: CapabilitiesProbe = PermissiveCapabilitiesProbe
		override val deviceHost: DeviceHost by lazy {
			androidDeviceHost(PlatformEnvironment.requireContext().androidContext)
		}
	}
