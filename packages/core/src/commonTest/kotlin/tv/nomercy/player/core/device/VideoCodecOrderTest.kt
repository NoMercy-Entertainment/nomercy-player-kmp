// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import kotlin.test.Test
import kotlin.test.assertEquals

class VideoCodecOrderTest {
	private fun version(
		codec: VideoCodec,
		height: Int = 1080,
	): SourceVersion {
		val picture = VideoFacts(codec, height * 16 / 9, height, frameRate = 24.0, bitDepth = 8, range = VideoRange.SDR)
		val id = "v:${codec.id}:$height"
		return SourceVersion(id, "https://example.com/$id.mp4", SourceContainer.MP4, 4_000_000, picture)
	}

	private fun ranked(
		versions: List<SourceVersion>,
		order: List<VideoCodec>,
	): List<VideoCodec?> =
		SourceChooser(UnaskedDeviceHost, PlaybackWishes(videoCodecOrder = order))
			.choose(SourceOffer("offer-1", versions, emptyList()))
			.ranked
			.map { source -> source.video?.codec }

	private val equalPictures: List<SourceVersion> =
		listOf(VideoCodec.H264, VideoCodec.H265, VideoCodec.AV1).map { codec -> version(codec) }

	@Test
	fun theCodecsOfTheAppGoFirstAndTheOthersFollowInTheDefaultOrder() {
		assertEquals(listOf(VideoCodec.AV1, VideoCodec.H265, VideoCodec.H264), ranked(equalPictures, emptyList()))
		assertEquals(
			listOf(VideoCodec.H264, VideoCodec.AV1, VideoCodec.H265),
			ranked(equalPictures, listOf(VideoCodec.H264)),
		)
	}

	@Test
	fun aBetterPictureStillGoesBeforeTheCodecOfTheApp() {
		val pictures: List<SourceVersion> = listOf(version(VideoCodec.H264, height = 720), version(VideoCodec.AV1))
		assertEquals(listOf(VideoCodec.AV1, VideoCodec.H264), ranked(pictures, listOf(VideoCodec.H264)))
	}
}
