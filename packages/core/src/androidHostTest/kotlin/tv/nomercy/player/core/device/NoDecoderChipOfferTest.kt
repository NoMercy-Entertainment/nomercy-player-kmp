// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import android.media.MediaCodecInfo.CodecProfileLevel
import androidx.annotation.OptIn
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

private const val AV1_MIME = "video/av01"

/** A server does not name the range or the rate of what it has not made yet. */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NoDecoderChipOfferTest {
	private val unmade = VideoFacts(VideoCodec.AV1, 1920, 804, bitDepth = 8)

	@BeforeTest
	fun installThePhonesDecoders() {
		InstalledDecoders.forget()
		InstalledDecoders.video(MimeTypes.VIDEO_H264, CodecProfileLevel.AVCProfileHigh, CodecProfileLevel.AVCLevel41)
		InstalledDecoders.video(AV1_MIME, CodecProfileLevel.AV1ProfileMain8, CodecProfileLevel.AV1Level51, isChip = false)
	}

	@AfterTest
	fun forgetTheDecoders() = InstalledDecoders.forget()

	@Test
	fun aMissingChipIsSaidAlsoWhenTheSourceNamesNoRange() {
		val verdict: Verdict = VideoDecoderJudge(AndroidVideoDecoders(), needsDecoderChip = true).judge(unmade)

		assertEquals(ReasonCode.NO_DECODER_CHIP, verdict.reason)
	}

	@Test
	fun aTargetForTheChipComesBeforeATargetInSoftware() {
		val offer =
			SourceOffer(
				id = "o",
				versions = emptyList(),
				targets = listOf(target("t:Av1:1080p", unmade), target("t:H264:1080p", unmade.copy(codec = VideoCodec.H264))),
			)
		val chooser = SourceChooser(AndroidDeviceHost(ApplicationProvider.getApplicationContext()))

		assertEquals(listOf("t:H264:1080p", "t:Av1:1080p"), chooser.choose(offer).ranked.map(PlayableSource::id))
	}

	private fun target(
		id: String,
		video: VideoFacts,
	): RequestableSource =
		RequestableSource(
			id = id,
			container = SourceContainer.HLS_FMP4,
			videoAction = SourceAction.ENCODE,
			soundAction = SourceAction.COPY,
			video = video,
		)
}
