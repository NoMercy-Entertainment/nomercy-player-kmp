// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.subtitles

import androidx.compose.ui.graphics.ImageBitmap
import tv.nomercy.player.video.subtitles.AssSurfaceFrame

/**
 * Premultiplied ARGB pixels as the toolkit's own bitmap. A class, because each
 * platform keeps buffers between frames and converts only the changed rows.
 */
internal expect class AssPictureSurface() {
	val reusesBitmaps: Boolean

	fun bitmap(
		frame: AssSurfaceFrame,
		frameWidth: Int,
		frameHeight: Int,
		replacePending: Boolean = false,
	): ImageBitmap

	/**
	 * The canvas has drawn every picture up to [painted]. The bitmap wraps native
	 * memory, so freeing one before this call is a read of freed memory.
	 */
	fun painted(painted: Int)
}
