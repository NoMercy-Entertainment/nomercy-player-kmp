// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import androidx.media3.common.MediaItem
import kotlin.math.roundToLong

private const val MILLIS_PER_SECOND = 1000

// Media3 reads this only for a live window, and leaves the speed alone once the viewer chose one.
internal fun followingItem(
	url: String,
	liveSync: LiveSyncOptions,
): MediaItem =
	MediaItem
		.Builder()
		.setUri(url)
		.setLiveConfiguration(
			MediaItem.LiveConfiguration
				.Builder()
				.setTargetOffsetMs((liveSync.targetLatency * MILLIS_PER_SECOND).roundToLong())
				.setMinPlaybackSpeed(1f)
				.setMaxPlaybackSpeed(liveSync.maxCatchUpRate.toFloat().coerceAtLeast(1f))
				.build(),
		).build()
