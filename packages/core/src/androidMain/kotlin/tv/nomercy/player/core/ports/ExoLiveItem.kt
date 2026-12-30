// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.exoplayer.DefaultLivePlaybackSpeedControl
import androidx.media3.exoplayer.LivePlaybackSpeedControl
import androidx.media3.exoplayer.hls.HlsManifest
import kotlin.math.roundToLong

private const val MILLIS_PER_SECOND = 1000
private const val MICROS_PER_SECOND = 1_000_000.0

// An explicit zero overrides the live playlist's default position.
internal fun initialPosition(startMs: Long): Long = if (startMs > 0) startMs else C.TIME_UNSET

internal class LiveSpeedControl(
	private val control: LivePlaybackSpeedControl = DefaultLivePlaybackSpeedControl.Builder().build(),
) : LivePlaybackSpeedControl by control {
	override fun getAdjustedPlaybackSpeed(
		liveOffsetUs: Long,
		bufferedDurationUs: Long,
	): Float = if (bufferedDurationUs <= 0L) 1f else control.getAdjustedPlaybackSpeed(liveOffsetUs, bufferedDurationUs)
}

// The first fragment after the failed second, or else the live edge.
internal fun secondsPast(
	player: Player,
	failedAt: Double,
): Double? {
	val manifest: HlsManifest? = player.currentManifest as? HlsManifest
	val nextFragmentUs: Long? =
		manifest
			?.mediaPlaylist
			?.segments
			?.firstOrNull { it.relativeStartTimeUs > failedAt * MICROS_PER_SECOND }
			?.relativeStartTimeUs
	if (nextFragmentUs != null) return nextFragmentUs / MICROS_PER_SECOND
	val timeline: Timeline = player.currentTimeline
	if (timeline.isEmpty) return null

	return timeline.getWindow(player.currentMediaItemIndex, Timeline.Window()).defaultPositionMs /
		MILLIS_PER_SECOND.toDouble()
}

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
