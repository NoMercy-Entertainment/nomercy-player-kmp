// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import java.awt.GraphicsEnvironment

/** Filled from the desktop host. A computer whose mpv gives no answer claims nothing. */
public actual fun platformDecodeProfile(): DeviceDecodeProfile =
	desktopDecodeProfile(desktopDeviceHost, mainScreenSize())

// What the panel reports, clamped to a rung, or the ceiling when the JVM cannot see a display at all.
private fun mainScreenSize(): DesktopScreenSize {
	val mode =
		runCatching {
			GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice.displayMode
		}.getOrNull() ?: return DesktopScreenSize(DecodeResolution.UHD, DecodeResolution.UHD)

	return DesktopScreenSize(
		width = DecodeResolution.clamp(maxOf(mode.width, mode.height)),
		height = DecodeResolution.clamp(minOf(mode.width, mode.height)),
	)
}
