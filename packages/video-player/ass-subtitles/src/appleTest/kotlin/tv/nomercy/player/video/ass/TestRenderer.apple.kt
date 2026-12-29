// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ass

import tv.nomercy.libass.AssPlatformContext
import tv.nomercy.libass.AssRenderer
import tv.nomercy.libass.AssRenderers

// Statically linked through cinterop, so it is always present on iOS and tvOS.
internal actual fun newTestRenderer(): AssRenderer? = AssRenderers.create(AssPlatformContext())

internal actual fun failedAllocation(): Throwable = OutOfMemoryError("Java heap space")
