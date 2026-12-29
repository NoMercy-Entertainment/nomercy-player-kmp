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

internal actual fun PlatformContext.forEngine(): AssPlatformContext = AssPlatformContext(androidContext)

// The file, its copies in the engine and the film all live in this heap.
private const val HEAP_SHARE = 4

internal actual fun deviceWholeFileBudgetBytes(): Long = Runtime.getRuntime().maxMemory() / HEAP_SHARE

internal actual fun Throwable.isFailedAllocation(): Boolean = this is OutOfMemoryError
