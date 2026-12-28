// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import android.content.Context
import android.media.MediaCodecInfo.CodecProfileLevel
import androidx.annotation.OptIn
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import tv.nomercy.player.core.ports.PlatformContext
import tv.nomercy.player.core.ports.PlatformEnvironment
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** What a server that only knows the older shape hears about this device. */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlatformDecodeProfileTest {
	@BeforeTest
	fun installTheContext() {
		InstalledDecoders.forget()
		PlatformEnvironment.install(PlatformContext(ApplicationProvider.getApplicationContext<Context>()))
	}

	@AfterTest
	fun forgetTheDevice() {
		InstalledDecoders.forget()
		PlatformEnvironment.reset()
	}

	private fun installHevc(profile: Int) =
		InstalledDecoders.video(
			MimeTypes.VIDEO_H265,
			profile,
			CodecProfileLevel.HEVCMainTierLevel51,
			largest = 3840 to 2160,
		)

	private fun claimed(codec: String): VideoCodecCapability = platformDecodeProfile().video.single { it.codec == codec }

	@Test
	fun theLargestPictureIsTheOneTheDecoderNames() {
		installHevc(CodecProfileLevel.HEVCProfileMain)

		val hevc: VideoCodecCapability = claimed(DecodeCodec.H265)
		assertEquals(3840 to 2160, hevc.maxWidth to hevc.maxHeight)
	}

	@Test
	fun hdrIsClaimedOnANormalScreenBecauseItIsShownInNormalColor() {
		installHevc(CodecProfileLevel.HEVCProfileMain10)

		val hevc: VideoCodecCapability = claimed(DecodeCodec.H265)
		assertEquals(10, hevc.maxBitDepth)
		assertEquals(listOf(HdrFormat.HDR10, HdrFormat.HDR10_PLUS, HdrFormat.HLG), hevc.hdrFormats)
		assertEquals(true, platformDecodeProfile().supportsHdr)
	}

	@Test
	fun anEightBitDecoderClaimsNoHdr() {
		installHevc(CodecProfileLevel.HEVCProfileMain)

		val hevc: VideoCodecCapability = claimed(DecodeCodec.H265)
		assertEquals(8, hevc.maxBitDepth)
		assertEquals(emptyList(), hevc.hdrFormats)
	}

	@Test
	fun h264IsTheFirstCodecAServerIsToldAbout() {
		installHevc(CodecProfileLevel.HEVCProfileMain)
		InstalledDecoders.video(MimeTypes.VIDEO_H264, CodecProfileLevel.AVCProfileHigh, CodecProfileLevel.AVCLevel41)

		assertEquals(listOf(DecodeCodec.H264, DecodeCodec.H265), platformDecodeProfile().video.map { it.codec })
	}

	@Test
	fun theSoftwareEngineAddsTenBitH264AndLeavesTheLimitsOfTheChip() {
		InstalledDecoders.video(MimeTypes.VIDEO_H264, CodecProfileLevel.AVCProfileHigh, CodecProfileLevel.AVCLevel41)
		installHevc(CodecProfileLevel.HEVCProfileMain)
		val device = AndroidDeviceHost(ApplicationProvider.getApplicationContext())
		val withSoftware =
			object : DeviceHost by device {
				override val videoDecoders: VideoDecoderHost = AndroidVideoDecoders { true }
			}

		val (h264, hevc) = DecodeProfileReader(withSoftware).read().video
		assertEquals(10 to 1920, h264.maxBitDepth to h264.maxWidth)
		assertEquals(8, hevc.maxBitDepth)
	}

	@Test
	fun onlyContainersThePlayerOpensAreClaimed() {
		val opened =
			listOf(DecodeContainer.HLS, DecodeContainer.MP4, DecodeContainer.MKV, DecodeContainer.WEBM, DecodeContainer.TS)

		assertEquals(opened, platformDecodeProfile().containers)
	}

	@Test
	fun surroundThatIsDecodedIsClaimedAndSoundWithoutADecoderIsNot() {
		InstalledDecoders.sound(MimeTypes.AUDIO_AAC, CodecProfileLevel.AACObjectLC)

		val sound: List<AudioCodecCapability> = platformDecodeProfile().audio
		assertEquals(listOf(DecodeCodec.AAC), sound.map { it.codec })
		// Android names no limit of its own for AAC; the question stops at 22.2.
		assertEquals(24, sound.single().maxChannels)
		assertEquals(true to false, sound.single().decode to sound.single().passthrough)
	}
}
