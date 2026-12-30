// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.plugins.cast

public expect fun defaultCastWaker(): CastWaker

public expect fun defaultDeviceDiscovery(): DeviceDiscovery

internal fun isSelectableCastRoute(
	isDefault: Boolean,
	isBluetooth: Boolean,
): Boolean = !isDefault && !isBluetooth
