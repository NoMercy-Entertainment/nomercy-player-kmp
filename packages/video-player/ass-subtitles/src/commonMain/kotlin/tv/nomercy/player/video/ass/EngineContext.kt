// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ass

import tv.nomercy.libass.AssPlatformContext
import tv.nomercy.player.core.ports.PlatformContext

internal expect fun PlatformContext.forEngine(): AssPlatformContext

/** The largest subtitle file this device can hold while the engine reads it. */
internal expect fun deviceWholeFileBudgetBytes(): Long

internal expect fun Throwable.isFailedAllocation(): Boolean
