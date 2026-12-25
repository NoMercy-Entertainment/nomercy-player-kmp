// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ass

import androidx.annotation.OptIn
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import tv.nomercy.libass.AssRenderer
import tv.nomercy.libass.DirectAssSurface

private const val MAX_DIRECT_WIDTH = 1920
private const val MAX_DIRECT_HEIGHT = 1080

// The direct GL surface of one overlay picture, when the renderer and size allow one.
// Every caller holds the lock on the effect.
@OptIn(UnstableApi::class)
internal class AssDirectDraw(
	private val preview: AssPreview,
) {
	var surface: DirectAssSurface? = null
		private set

	fun draws(
		size: Size,
		renderer: AssRenderer?,
	): Boolean {
		if (renderer == null && surface != null) return true
		val fits = size.width in 1..MAX_DIRECT_WIDTH && size.height in 1..MAX_DIRECT_HEIGHT
		return fits && DirectAssSurface.supports(renderer)
	}

	fun create(
		size: Size,
		spareTexture: Boolean,
		motionCache: Boolean,
	): DirectAssSurface {
		val created = DirectAssSurface(size.width, size.height, spareTexture, motionCache)
		created.enableReadAhead(preview.inputs)
		surface = created
		return created
	}

	// True when there was a surface to drop.
	fun drop(): Boolean {
		val dropped = surface ?: return false
		dropped.cancelReadAhead()
		surface = null
		return true
	}
}
