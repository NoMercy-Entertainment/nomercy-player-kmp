// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.music

import tv.nomercy.player.core.media.PlaylistItem
import tv.nomercy.player.music.queue.SimilarityEngine

/** The music parts `NMMusicPlayer.setup` takes. Null leaves the part out. */
public data class MusicSubsystems(
	val similarityEngine: SimilarityEngine<PlaylistItem>? = null,
)
