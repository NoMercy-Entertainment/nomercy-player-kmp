// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

/** AVPlayer is the one engine here, so the older profile is the host's answers in the older shape. */
public actual fun platformDecodeProfile(): DeviceDecodeProfile = DecodeProfileReader(AppleDeviceHost()).read()
