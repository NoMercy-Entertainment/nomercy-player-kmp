// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.Subscription

// Watches the playhead for the end of one named region.
//
// Replaces any window already open. Two watchers on one playhead both fire, and
// the second one's boundary is about a region the viewer has left.
internal class SegmentWatch(
	private val player: NMVideoPlayer,
	private val scope: CoroutineScope,
) {
	private var generation: Long = 0L
	private var watch: Subscription? = null

	// The seek comes first, so a refused seek refuses the whole thing.
	suspend fun open(
		segment: SegmentBoundary,
		onEnd: SegmentEndBehaviour,
	) {
		player.clearSegment()
		val opened: Long = generation
		player.time(segment.startTime)
		if (opened != generation) return
		watch =
			player.on(CoreEvents.Time) { update ->
				if (update.time >= segment.endTime) close(segment, onEnd, opened)
			}
	}

	fun clear() {
		generation++
		watch?.dispose()
		watch = null
	}

	// Announced first, then acted on, so a "skip intro" button comes down at the
	// boundary whether the window loops, holds or lets playback run on.
	// Loop stays open. The others close, unless a listener opened a new window.
	private fun close(
		segment: SegmentBoundary,
		onEnd: SegmentEndBehaviour,
		opened: Long,
	) {
		player.emit(VideoEvents.SegmentBoundary, segment)

		scope.launch {
			if (opened == generation) {
				when (onEnd) {
					SegmentEndBehaviour.Loop -> player.time(segment.startTime)
					SegmentEndBehaviour.Hold -> player.pause()
					SegmentEndBehaviour.Advance -> Unit
				}
				if (onEnd != SegmentEndBehaviour.Loop && opened == generation) player.clearSegment()
			}
		}
	}
}
