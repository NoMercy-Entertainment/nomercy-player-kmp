// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import tv.nomercy.player.core.media.PlaylistItem

public fun interface SimilaritySource<T : PlaylistItem> {
	public suspend fun findSimilar(
		seed: T,
		limit: Int?,
		excludeIds: List<String>,
		minScore: Double?,
	): List<T>
}
