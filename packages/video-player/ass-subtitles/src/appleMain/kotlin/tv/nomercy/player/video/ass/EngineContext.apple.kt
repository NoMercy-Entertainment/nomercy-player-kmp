// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ass

import platform.Foundation.NSProcessInfo
import tv.nomercy.libass.AssPlatformContext
import tv.nomercy.player.core.ports.PlatformContext

internal actual fun PlatformContext.forEngine(): AssPlatformContext = AssPlatformContext()

private const val MEMORY_SHARE = 16u

// No app is told its limit: a sixteenth of the device's memory stays well inside it.
internal actual fun deviceWholeFileBudgetBytes(): Long =
	(NSProcessInfo.processInfo.physicalMemory / MEMORY_SHARE).toLong()

internal actual fun Throwable.isFailedAllocation(): Boolean = this is OutOfMemoryError
