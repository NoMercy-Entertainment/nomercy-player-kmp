// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.cinterop.CValue
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.useContents
import platform.AVFoundation.AVPlayer
import platform.AVFoundation.AVPlayerItem
import platform.AVFoundation.AVPlayerItemAccessLogEvent
import platform.AVFoundation.accessLog
import platform.AVFoundation.currentItem
import platform.AVFoundation.preferredPeakBitRate
import platform.AVFoundation.presentationSize
import platform.AVFoundation.replaceCurrentItemWithPlayerItem
import platform.AVFoundation.setPreferredMaximumResolution
import platform.CoreGraphics.CGSize
import platform.CoreGraphics.CGSizeMake
import tv.nomercy.player.core.media.QualityDescriptor

@OptIn(ExperimentalForeignApi::class)
internal fun AVPlayer.renditionSize(): VideoSize? =
	currentItem?.presentationSize?.useContents { VideoSize.of(width.toInt(), height.toInt()) }

@OptIn(ExperimentalForeignApi::class)
internal fun AVPlayer.currentRendition(): QualityLevel? {
	val item: AVPlayerItem = currentItem ?: return null
	val size: CValue<CGSize> = item.presentationSize
	val height: Int = size.useContents { height }.toInt()
	if (height <= 0) return null

	return QualityLevel(
		height = height,
		bitrate =
			AVTrackMapper.bitrateOf(
				item
					.accessLog()
					?.events
					?.lastOrNull()
					?.let { (it as? AVPlayerItemAccessLogEvent)?.indicatedBitrate?.toFloat() } ?: 0f,
			),
		codec = "unknown",
		dynamicRange = DynamicRange.SDR,
		width = size.useContents { width }.toInt().takeIf { it > 0 },
	)
}

@OptIn(ExperimentalForeignApi::class)
internal class AVPlayerQuality(
	private val player: AVPlayer,
	val playingLevel: PlayingLevel,
) {
	private val lock = SynchronizedObject()
	private var starting = false
	private var limit = DEFAULT_START_BITRATE_LIMIT
	var ladder: Collection<QualityDescriptor> = emptyList()
		set(value) {
			synchronized(lock) {
				field = value
				player.currentItem?.let { applyLimits(it) }
			}
		}

	fun startBitrateLimit(bitsPerSecond: Int) {
		synchronized(lock) { limit = bitsPerSecond.coerceAtLeast(0) }
	}

	fun attach(
		item: AVPlayerItem,
		adaptive: Boolean,
	) {
		synchronized(lock) {
			starting = adaptive && limit > 0
			if (adaptive) applyLimits(item)
			player.replaceCurrentItemWithPlayerItem(item)
		}
	}

	private fun applyLimits(item: AVPlayerItem) {
		capToLadder(item, ladder)
		if (starting) {
			val ceiling = item.preferredPeakBitRate.takeIf { it > 0 } ?: limit.toDouble()
			item.preferredPeakBitRate = minOf(ceiling, limit.toDouble())
		}
	}

	// The observer runs on its own queue. A viewer can choose the same number
	// as the startup cap, so comparing bitrates cannot tell who owns the cap.
	fun playing(item: AVPlayerItem) {
		val level = player.currentRendition() ?: return
		synchronized(lock) {
			if (player.currentItem != item) return
			if (starting) {
				starting = false
				capToLadder(item, ladder)
			}
		}
		playingLevel.seen(listOf(level), 0)
	}

	fun select(level: QualityLevel?) {
		synchronized(lock) {
			starting = false
			val item = player.currentItem ?: return
			if (level == null) capToLadder(item, ladder) else item.preferredPeakBitRate = level.bitrate.toDouble()
		}
	}
}

@OptIn(ExperimentalForeignApi::class)
private fun capToLadder(
	item: AVPlayerItem,
	ladder: Collection<QualityDescriptor>,
) {
	if (ladder.isEmpty()) {
		// Zero is AVFoundation's "no limit" on both; a stale cap would pin a ladder no longer played.
		item.preferredPeakBitRate = 0.0
		item.setPreferredMaximumResolution(CGSizeMake(0.0, 0.0))
		return
	}

	item.preferredPeakBitRate = ladder.maxOf { it.bitrate }.toDouble()

	// A descriptor carries no width, so it is over-estimated: too narrow would cap a scope print out.
	val tallest: Int = ladder.maxOf { it.height }
	item.setPreferredMaximumResolution(
		CGSizeMake(
			(tallest * WIDEST_RATIO_NUMERATOR / WIDEST_RATIO_DENOMINATOR).toDouble(),
			tallest.toDouble(),
		),
	)
}

// Allow a 21:9 picture when the ladder gives only a height.
private const val WIDEST_RATIO_NUMERATOR = 21
private const val WIDEST_RATIO_DENOMINATOR = 9
