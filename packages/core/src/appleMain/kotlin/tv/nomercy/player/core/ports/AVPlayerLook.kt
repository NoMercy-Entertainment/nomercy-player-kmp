// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package tv.nomercy.player.core.ports

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.readValue
import kotlinx.cinterop.useContents
import kotlinx.cinterop.value
import platform.AVFoundation.AVAsset
import platform.AVFoundation.AVErrorDecoderNotFound
import platform.AVFoundation.AVErrorMediaTypeKey
import platform.AVFoundation.AVFoundationErrorDomain
import platform.AVFoundation.AVKeyValueStatusLoaded
import platform.AVFoundation.AVMediaTypeAudio
import platform.AVFoundation.AVMediaTypeVideo
import platform.AVFoundation.AVPlayer
import platform.AVFoundation.AVPlayerItem
import platform.AVFoundation.AVPlayerItemAccessLogEvent
import platform.AVFoundation.AVPlayerItemErrorLogEvent
import platform.AVFoundation.AVPlayerItemTrack
import platform.AVFoundation.CMTimeRangeValue
import platform.AVFoundation.accessLog
import platform.AVFoundation.currentItem
import platform.AVFoundation.errorLog
import platform.AVFoundation.loadedTimeRanges
import platform.AVFoundation.nominalFrameRate
import platform.AVFoundation.outputObscuredDueToInsufficientExternalProtection
import platform.AVFoundation.rate
import platform.AVFoundation.tracks
import platform.AVFoundation.tracksWithMediaType
import platform.CoreMedia.CMTimeGetSeconds
import platform.CoreMedia.CMTimeRangeGetEnd
import platform.Foundation.NSError
import platform.Foundation.NSURLErrorDomain
import platform.Foundation.NSUnderlyingErrorKey
import platform.Foundation.NSValue
import tv.nomercy.player.core.device.AppleError
import tv.nomercy.player.core.device.ApplePlaybackLook
import tv.nomercy.player.core.device.decoder

/** What the player shows now, for the watching of playback. */
internal fun AVPlayer.look(seconds: Double): ApplePlaybackLook {
	val item: AVPlayerItem? = currentItem
	return ApplePlaybackLook(
		seconds = seconds,
		isPlaying = rate == 1f,
		bufferedAheadSeconds = item?.let { bufferedEnd(it) - seconds } ?: 0.0,
		droppedFrames = item?.let(::droppedFrames),
		framesPerSecond = item?.let(::framesPerSecond) ?: 0.0,
		isObscured = outputObscuredDueToInsufficientExternalProtection,
	)
}

/** Whether a key of the asset loaded, and the error when it did not. */
internal fun loadStateOf(
	asset: AVAsset,
	key: String,
): Pair<Long, NSError?> =
	memScoped {
		val error: ObjCObjectVar<NSError?> = alloc()
		val status: Long = asset.statusOfValueForKey(key, error.ptr)
		status to error.value
	}

/** The error of an item or an asset, with the last answer of the server in the item's log. */
internal fun appleError(
	error: NSError?,
	item: AVPlayerItem? = null,
	audioOnly: Boolean = false,
	logged: AppleLogEntry? = appleLog(item).lastOrNull(),
): AppleError {
	val causes = generateSequence(error) { it.userInfo[NSUnderlyingErrorKey] as? NSError }.take(MAX_CAUSES).toList()
	val cause = causes.firstOrNull { it.domain == NSURLErrorDomain } ?: error
	val media = causes.firstNotNullOfOrNull { it.userInfo[AVErrorMediaTypeKey] as? String }
	val under = causes.firstOrNull { it !== cause }
	return AppleError(
		domain = cause?.domain ?: logged?.domain,
		code = cause?.code ?: logged?.code ?: 0L,
		httpStatus = logged?.status() ?: 0,
		text = cause?.localizedDescription,
		underlying = under?.let { "${it.domain} ${it.code}" },
		mediaType = media ?: AVMediaTypeAudio.takeIf { audioOnly },
	)
}

private const val MAX_CAUSES = 8

internal fun onlySoundTrack(
	audioTracks: Int,
	videoTracks: Int,
): Boolean = audioTracks == 1 && videoTracks == 0

internal fun AppleError.withTrackEvidence(asset: AVAsset): AppleError {
	val missing = domain == AVFoundationErrorDomain && code == AVErrorDecoderNotFound
	if (!missing || decoder() != null) return this
	if (loadStateOf(asset, "tracks").first != AVKeyValueStatusLoaded) return this
	val audio = asset.tracksWithMediaType(AVMediaTypeAudio)
	val video = asset.tracksWithMediaType(AVMediaTypeVideo)
	val sound = onlySoundTrack(audio.size, video.size)
	return if (sound) copy(mediaType = AVMediaTypeAudio) else this
}

/** The item's error log, oldest first. */
internal fun appleLog(item: AVPlayerItem?): List<AppleLogEntry> =
	item?.errorLog()?.events.orEmpty().mapNotNull { event ->
		(event as? AVPlayerItemErrorLogEvent)?.let {
			AppleLogEntry(it.errorDomain, it.errorStatusCode, it.errorComment)
		}
	}

// NSValue-boxed CMTimeRanges, unwrapped. An indefinite CMTime reads back as NaN and one bad entry
// would make the whole timeline look unbuffered, so it is dropped rather than clamped.
@OptIn(ExperimentalForeignApi::class)
internal fun rangesOf(values: List<*>?): List<TimeRange> =
	values.orEmpty().mapNotNull { boxed ->
		(boxed as? NSValue)?.CMTimeRangeValue?.useContents {
			val from: Double = CMTimeGetSeconds(start.readValue())
			val length: Double = CMTimeGetSeconds(duration.readValue())
			val isReal: Boolean = from.isFinite() && length.isFinite()
			if (isReal && length > 0.0) TimeRange(from, from + length) else null
		}
	}

private fun bufferedEnd(item: AVPlayerItem): Double =
	item.loadedTimeRanges
		.filterIsInstance<NSValue>()
		.maxOfOrNull { value -> CMTimeGetSeconds(CMTimeRangeGetEnd(value.CMTimeRangeValue)) }
		?: 0.0

private fun droppedFrames(item: AVPlayerItem): Int? =
	item
		.accessLog()
		?.events
		?.filterIsInstance<AVPlayerItemAccessLogEvent>()
		?.map { it.numberOfDroppedVideoFrames.toInt() }
		?.filter { it >= 0 }
		?.takeIf { it.isNotEmpty() }
		?.sum()

private fun framesPerSecond(item: AVPlayerItem): Double =
	item.tracks
		.filterIsInstance<AVPlayerItemTrack>()
		.map { track ->
			track.assetTrack?.nominalFrameRate?.takeIf { it > 0 } ?: track.currentVideoFrameRate
		}.firstOrNull { it > 0 }
		?.toDouble() ?: 0.0
