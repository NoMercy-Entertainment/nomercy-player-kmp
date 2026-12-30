// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.TrackGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import tv.nomercy.player.core.device.DeviceHost
import tv.nomercy.player.core.device.HostAnswer
import tv.nomercy.player.core.device.Proof
import tv.nomercy.player.core.device.ScreenFacts
import tv.nomercy.player.core.device.SourceContainer
import tv.nomercy.player.core.device.SourceVersion
import tv.nomercy.player.core.device.UnaskedDeviceHost
import tv.nomercy.player.core.device.VariantCodecs
import tv.nomercy.player.core.device.VideoCodec
import tv.nomercy.player.core.device.VideoFacts
import tv.nomercy.player.core.device.VideoRange
import tv.nomercy.player.core.device.rangeOf
import tv.nomercy.player.core.media.DynamicRange
import tv.nomercy.player.core.media.QualityDescriptor
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

private const val PLAYLIST_URL = "https://example.com/master.m3u8"

/** ExoPlayer with one playlist that holds more than one codec. */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VariantCodecOrderTest {
	private var appOrder: List<VideoCodec> = emptyList()
	private var declared: List<QualityDescriptor> = emptyList()
	private val average: DefaultBandwidthMeter =
		DefaultBandwidthMeter.Builder(ApplicationProvider.getApplicationContext()).build()
	private var screen = UnaskedDeviceHost.screen()
	private val device =
		object : DeviceHost by UnaskedDeviceHost {
			override fun screen(): ScreenFacts = screen
		}
	private val selector =
		trackSelector(average, VariantCodecs(device, { format -> declared.rangeOf(format) }, { appOrder }))

	@BeforeTest
	fun startSelector() {
		selector.init({ }, average)
		selector.parameters = selector.buildUponParameters().clearViewportSizeConstraints().build()
	}

	private fun variant(
		sampleType: String,
		height: Int,
		bitrate: Int = height * 4_000,
	): Format =
		Format
			.Builder()
			.setId("${sampleType.substringAfter('/')} $height")
			.setSampleMimeType(sampleType)
			.setWidth(height * 16 / 9)
			.setHeight(height)
			.setPeakBitrate(bitrate)
			.build()

	private fun openIds(vararg variants: Format): List<String?> = selector.selectFrom(TrackGroup(*variants)).openIds()

	@Test
	fun theLargestPictureGoesBeforeTheCodec() {
		val large: Format = variant(MimeTypes.VIDEO_H264, 2160)
		val small: Format = variant(MimeTypes.VIDEO_H264, 720)

		assertEquals(listOf<String?>("avc 2160", "avc 720"), openIds(variant(MimeTypes.VIDEO_AV1, 1080), small, large))
	}

	@Test
	fun theCodecOfTheAppGoesFirstBetweenEqualPictures() {
		val variants = arrayOf(variant(MimeTypes.VIDEO_H264, 1080), variant(MimeTypes.VIDEO_AV1, 1080))
		assertEquals(listOf<String?>("av01 1080"), openIds(*variants))

		appOrder = listOf(VideoCodec.H264)
		assertEquals(listOf<String?>("avc 1080"), openIds(*variants))
	}

	// quality/hdr-choice
	@Test
	fun aPlayableHdrPictureCanBeatAHigherResolutionSdrPicture() {
		screen = screen.copy(ranges = HostAnswer.Known(setOf(VideoRange.HDR10), Proof.NotKnown))
		declared =
			listOf(
				QualityDescriptor(height = 2160, bitrate = 8_000_000, dynamicRange = DynamicRange.Sdr),
				QualityDescriptor(height = 1080, bitrate = 5_000_000, dynamicRange = DynamicRange.Hdr10),
			)
		val taller = variant(MimeTypes.VIDEO_AV1, 2160, bitrate = 8_000_000)
		val hdr = variant(MimeTypes.VIDEO_H265, 1080, bitrate = 5_000_000)

		assertEquals(listOf<String?>("hevc 1080"), openIds(taller, hdr))
	}

	@Test
	fun hdrGoesBeforeTheCodecAlsoNextToAnSdrVariantOfTheSameSize() {
		declared =
			listOf(
				QualityDescriptor(height = 1080, bitrate = 4_000_000, dynamicRange = DynamicRange.Sdr),
				QualityDescriptor(height = 1080, bitrate = 9_000_000, dynamicRange = DynamicRange.Hdr10),
			)
		val normal: Format = variant(MimeTypes.VIDEO_AV1, 1080, bitrate = 4_000_000)
		val hdr: Format = variant(MimeTypes.VIDEO_H265, 1080, bitrate = 9_000_000)

		assertEquals(listOf<String?>("hevc 1080"), openIds(normal, hdr))
	}

	@Test
	fun aVariantThatTheOfferLeavesOutGivesItsCodecNoAdvantage() {
		appOrder = listOf(VideoCodec.H264)
		val open: List<SourceVersion> =
			listOf(VideoCodec.H264 to 720, VideoCodec.AV1 to 1080).map { (codec, height) ->
				val picture = VideoFacts(codec, height * 16 / 9, height)
				SourceVersion("v:$height", PLAYLIST_URL, SourceContainer.HLS_FMP4, video = picture, variantUri = "$height.m3u8")
			}
		selector.offered.newItem(open)
		val addresses: Map<String, String> =
			mapOf("avc 720" to "720.m3u8", "av01 1080" to "1080.m3u8", "avc 2160" to "2160.m3u8")
		selector.offered.listed(VariantAddresses(PLAYLIST_URL, addresses))
		val variants =
			arrayOf(variant(MimeTypes.VIDEO_H264, 720), variant(MimeTypes.VIDEO_AV1, 1080), variant(MimeTypes.VIDEO_H264, 2160))

		assertEquals(listOf<String?>("av01 1080"), openIds(*variants))
	}

	@Test
	fun aPictureLargerThanTheScreenGivesItsCodecNoAdvantage() {
		selector.parameters = selector.buildUponParameters().setViewportSize(1920, 1080, true).build()
		val small: Format = variant(MimeTypes.VIDEO_H264, 720)
		val tooLarge: Format = variant(MimeTypes.VIDEO_H264, 2160)

		assertEquals(listOf<String?>("av01 1080"), openIds(small, variant(MimeTypes.VIDEO_AV1, 1080), tooLarge))
	}
}
