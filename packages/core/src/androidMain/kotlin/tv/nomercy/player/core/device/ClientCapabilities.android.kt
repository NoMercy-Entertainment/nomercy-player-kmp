// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import tv.nomercy.player.core.ports.PlatformEnvironment

public actual fun platformDecodeProfile(): DeviceDecodeProfile =
	DecodeProfileReader(androidDeviceHost(PlatformEnvironment.requireContext().androidContext)).read()
