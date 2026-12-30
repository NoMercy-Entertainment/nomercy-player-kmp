// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import kotlinx.cinterop.ExperimentalForeignApi
import platform.AVFAudio.AVAudioSessionMediaServicesWereResetNotification
import platform.AVFoundation.AVPlayerItem
import platform.AVFoundation.AVPlayerItemDidPlayToEndTimeNotification
import platform.AVFoundation.AVPlayerItemFailedToPlayToEndTimeErrorKey
import platform.AVFoundation.AVPlayerItemFailedToPlayToEndTimeNotification
import platform.AVFoundation.AVPlayerItemNewAccessLogEntryNotification
import platform.AVFoundation.AVPlayerItemNewErrorLogEntryNotification
import platform.AVFoundation.AVPlayerItemPlaybackStalledNotification
import platform.Foundation.NSError
import platform.Foundation.NSNotification
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.darwin.dispatch_async
import platform.darwin.dispatch_queue_create

// All item notifications and the periodic observer share one log cursor on this queue.
@OptIn(ExperimentalForeignApi::class)
internal class AppleItemObservers(
	private val active: (Any?) -> AVPlayerItem?,
	private val ended: (AVPlayerItem) -> Unit,
	private val failed: (AVPlayerItem, NSError?) -> Unit,
	private val signal: (AVPlayerItem, Boolean) -> Unit,
	reset: () -> Unit,
) {
	val queue = dispatch_queue_create("tv.nomercy.player.avplayer.observer", null)
	private val center = NSNotificationCenter.defaultCenter
	private val observers =
		listOf(
			AVPlayerItemDidPlayToEndTimeNotification,
			AVPlayerItemFailedToPlayToEndTimeNotification,
			AVPlayerItemNewErrorLogEntryNotification,
			AVPlayerItemNewAccessLogEntryNotification,
			AVPlayerItemPlaybackStalledNotification,
		).map { name ->
			center.addObserverForName(name, null, null) { notification ->
				if (notification != null) dispatch_async(queue) { receive(notification) }
			}
		}
	private val resetObserver =
		center.addObserverForName(
			AVAudioSessionMediaServicesWereResetNotification,
			null,
			NSOperationQueue.mainQueue,
		) { _ -> reset() }

	private fun receive(notification: NSNotification) {
		val item = active(notification.`object`) ?: return
		when (notification.name) {
			AVPlayerItemDidPlayToEndTimeNotification -> ended(item)
			AVPlayerItemFailedToPlayToEndTimeNotification -> {
				val cause = notification.userInfo?.get(AVPlayerItemFailedToPlayToEndTimeErrorKey) as? NSError
				failed(item, cause ?: item.error)
			}
			else -> signal(item, notification.name == AVPlayerItemPlaybackStalledNotification)
		}
	}

	fun release() {
		observers.forEach { center.removeObserver(it) }
		center.removeObserver(resetObserver)
	}
}
