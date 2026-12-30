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
import tv.nomercy.player.video.subtitles.SidecarSubtitleCues

// Watches the playhead for the end of one named region.
//
// Replaces any window already open. Two watchers on one playhead both fire, and
// the second one's boundary is about a region the viewer has left.
internal class SegmentWatch(
	private val player: NMVideoPlayer,
	private val scope: CoroutineScope,
	private val channels: List<SidecarSubtitleCues>,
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
		player.time(segment.startSec)
		if (opened != generation) return
		if (onEnd == SegmentEndBehaviour.Hold) channels.forEach { it.holdAt = segment.endTime }
		var closing = false
		watch =
			player.on(CoreEvents.Time) { update ->
				if (!closing && update.time >= segment.endSec) {
					closing = true
					player.emit(VideoEvents.SegmentBoundary, segment.withAction(onEnd))
					scope.launch {
						if (opened == generation) finish(segment, onEnd)
						closing = false
					}
				}
			}
	}

	fun clear() {
		channels.forEach { it.holdAt = null }
		generation++
		watch?.dispose()
		watch = null
	}

	private suspend fun finish(
		segment: SegmentBoundary,
		onEnd: SegmentEndBehaviour,
	) {
		if (onEnd == SegmentEndBehaviour.Loop) {
			player.time(segment.startSec)
		} else {
			player.clearSegment()
			if (onEnd == SegmentEndBehaviour.Hold) player.pause()
		}
	}
}
