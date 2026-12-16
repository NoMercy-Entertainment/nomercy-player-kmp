// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.subtitles

internal actual object AssCadence {
	actual val enabled: Boolean = false

	actual fun nowNs(): Long = 0L

	actual fun log(message: String): Unit = Unit
}
