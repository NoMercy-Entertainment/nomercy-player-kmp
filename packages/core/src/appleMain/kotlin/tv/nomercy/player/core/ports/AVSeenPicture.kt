// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

@file:OptIn(ExperimentalForeignApi::class)

package tv.nomercy.player.core.ports

import kotlinx.cinterop.ExperimentalForeignApi
import platform.AVFoundation.AVMediaTypeVideo
import platform.AVFoundation.AVPlayer
import platform.AVFoundation.AVPlayerItem
import platform.AVFoundation.AVPlayerItemTrack
import platform.AVFoundation.AVPlayerItemVideoOutput
import platform.AVFoundation.addOutput
import platform.AVFoundation.asset
import platform.AVFoundation.currentItem
import platform.AVFoundation.currentTime
import platform.AVFoundation.externalPlaybackActive
import platform.AVFoundation.hasProtectedContent
import platform.AVFoundation.mediaType
import platform.AVFoundation.removeOutput
import platform.AVFoundation.tracks
import tv.nomercy.player.core.device.ApplePlaybackLook
import tv.nomercy.player.core.events.Subscription
import kotlin.concurrent.Volatile

/** Null where nobody can see; [hasNewFrame] is asked only where somebody can. */
internal fun seenFrame(
	isProtected: Boolean,
	isElsewhere: Boolean,
	hasVideo: Boolean,
	hasNewFrame: () -> Boolean,
): Boolean? {
	val isOutOfSight = isProtected || isElsewhere
	return if (isOutOfSight || !hasVideo) null else hasNewFrame()
}

/**
 * Whether the item gave a picture. Asks its video output for a new buffer and copies none; the output
 * is taken off again after the first one. Null where nobody can see: sound only, protected, AirPlay.
 */
internal class AVSeenPicture(
	visibility: VisibilityMonitor = defaultVisibilityMonitor(),
) {
	private var item: AVPlayerItem? = null
	private var output: AVPlayerItemVideoOutput? = null
	private var hasSeen: Boolean = false

	// In the background no buffer comes, which would read as a black picture.
	@Volatile
	private var isAway: Boolean = !visibility.isVisible()
	private val watching: Subscription = visibility.subscribe { isAway = !it }

	/** [look] with what the item shows, or marked hidden. */
	fun seen(
		look: ApplePlaybackLook,
		player: AVPlayer,
	): ApplePlaybackLook = if (isAway) look.copy(isHidden = true) else look.copy(hasPicture = look(player))

	fun release(): Unit = watching.dispose()

	fun look(player: AVPlayer): Boolean? {
		val current: AVPlayerItem = player.currentItem ?: return null
		// Each read makes a new Kotlin wrapper, so identity would attach a fresh, still empty output every look.
		if (current != item) follow(current)
		if (hasSeen) return true
		return seenFrame(current.asset.hasProtectedContent, player.externalPlaybackActive, hasVideo(current)) {
			lookAt(current)
		}
	}

	private fun lookAt(current: AVPlayerItem): Boolean {
		val watched: AVPlayerItemVideoOutput = output ?: attach(current)
		hasSeen = watched.hasNewPixelBufferForItemTime(current.currentTime())
		if (hasSeen) detach()
		return hasSeen
	}

	private fun follow(next: AVPlayerItem) {
		detach()
		item = next
		hasSeen = false
	}

	private fun attach(target: AVPlayerItem): AVPlayerItemVideoOutput {
		val added = AVPlayerItemVideoOutput(pixelBufferAttributes = null)
		target.addOutput(added)
		output = added
		return added
	}

	private fun detach() {
		output?.let { item?.removeOutput(it) }
		output = null
	}

	private fun hasVideo(target: AVPlayerItem): Boolean =
		target.tracks
			.filterIsInstance<AVPlayerItemTrack>()
			.any { it.assetTrack?.mediaType == AVMediaTypeVideo }
}
