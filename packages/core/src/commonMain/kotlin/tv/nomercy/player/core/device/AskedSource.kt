// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

/** Small enough for every decoder, so a no is about the codec or the range and never about the size. */
internal val SMALL_PICTURE: VideoFacts =
	VideoFacts(VideoCodec.H265, 640, 360, frameRate = 24.0, bitDepth = 8, range = VideoRange.SDR)

internal fun smallHdrPicture(
	codec: VideoCodec,
	range: VideoRange,
	hdrVersion: String?,
): VideoFacts = SMALL_PICTURE.copy(codec = codec, bitDepth = 10, range = range, hdrVersion = hdrVersion)

/** A source that stands for one question about the device. */
internal fun askedSource(
	container: SourceContainer = SourceContainer.HLS_FMP4,
	video: VideoFacts? = null,
	sound: SoundFacts? = null,
): SourceVersion =
	SourceVersion(id = container.id, url = "", container = container, video = video, sound = listOfNotNull(sound))
