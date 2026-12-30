// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import tv.nomercy.player.core.cues.SpriteCue
import tv.nomercy.player.core.media.PlaylistItem

public interface ThumbnailSource {
	public suspend fun load(item: PlaylistItem): Boolean

	public fun lookup(timeSeconds: Double): SpriteCue?

	public fun unload()
}
