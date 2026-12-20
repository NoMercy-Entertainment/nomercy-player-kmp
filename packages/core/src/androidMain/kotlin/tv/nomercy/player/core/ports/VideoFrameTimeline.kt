// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.video.VideoFrameMetadataListener

// A listener belongs to exactly one decoding timeline. Swapping the listener
// and its clock together keeps a late callback on the old clock, even when
// the previous decoder is still finishing a picture on its playback thread.
@androidx.annotation.OptIn(UnstableApi::class)
internal class VideoFrameTimeline(
	private val announce: (Long, Long) -> Unit,
) {
	private inner class Stream {
		val clock = PresentedFrameClock()
		val listener =
			VideoFrameMetadataListener { ptsUs, releaseNs, _, _ ->
				// Media3 replays the cached texture with TIME_UNSET on a paused
				// effect change. That refresh has no new presentation deadline.
				if (releaseNs == C.TIME_UNSET) return@VideoFrameMetadataListener
				clock.onFrame(ptsUs, releaseNs)
				if (current === this) announce(ptsUs, releaseNs)
			}
	}

	@Volatile private var current = Stream()

	val listener: VideoFrameMetadataListener get() = current.listener

	fun timeAt(nowNs: Long): Double? = current.clock.timeAt(nowNs)

	fun reset() {
		current = Stream()
	}
}
