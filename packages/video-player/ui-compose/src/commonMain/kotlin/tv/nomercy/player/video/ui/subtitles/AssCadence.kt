// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.subtitles

/**
 * Per-stage timing of the subtitle pipeline, off unless the platform asks for it.
 *
 * On Android: `adb shell setprop log.tag.AssCadence DEBUG` before the player opens,
 * then `adb logcat -s AssCadence`.
 */
internal expect object AssCadence {
	val enabled: Boolean

	fun nowNs(): Long

	fun log(message: String)
}
