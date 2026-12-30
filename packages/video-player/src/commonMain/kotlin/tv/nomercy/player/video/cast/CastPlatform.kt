// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.cast

import tv.nomercy.player.core.plugins.cast.defaultCastWaker as sharedWaker
import tv.nomercy.player.core.plugins.cast.defaultDeviceDiscovery as sharedDiscovery

@Deprecated("Use tv.nomercy.player.core.plugins.cast.defaultCastWaker")
public fun defaultCastWaker(): tv.nomercy.player.core.plugins.cast.CastWaker = sharedWaker()

@Deprecated("Use tv.nomercy.player.core.plugins.cast.defaultDeviceDiscovery")
public fun defaultDeviceDiscovery(): tv.nomercy.player.core.plugins.cast.DeviceDiscovery = sharedDiscovery()
