// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import tv.nomercy.player.core.media.Chapter
import tv.nomercy.player.core.media.PlaylistItem

public interface ChapterSource {
	public suspend fun load(item: PlaylistItem): List<Chapter>

	public fun current(timeSeconds: Double): Chapter?

	public fun all(): List<Chapter>

	public fun unload()
}
